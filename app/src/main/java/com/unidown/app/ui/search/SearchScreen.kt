package com.unidown.app.ui.search

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import com.unidown.app.UniDownApp
import com.unidown.app.data.db.DownloadStatus
import com.unidown.app.data.model.DownloadInfoModel
import com.unidown.app.data.model.MediaLink
import com.unidown.app.data.model.PlaylistEntry
import com.unidown.app.data.model.SubtitleTrack
import com.unidown.app.data.prefs.DownloadPathMode
import com.unidown.app.engine.downloader.DownloadService
import com.unidown.app.engine.extractor.EngineInitState
import com.unidown.app.engine.extractor.MediaExtractorEngine
import com.unidown.app.engine.extractor.SiteCookieRequiredException
import com.unidown.app.engine.extractor.YtDlpManager
import com.unidown.app.engine.instagram.IgUrlKind
import com.unidown.app.engine.instagram.InstagramExtractor
import com.unidown.app.engine.instagram.InstagramLoginRequiredException
import com.unidown.app.ui.common.FormatUtils
import com.unidown.app.ui.instagram.InstagramLoginActivity
import com.unidown.app.ui.instagram.InstagramProfileDialog
import com.unidown.app.ui.security.SiteCookieLoginActivity
import com.unidown.app.ui.theme.BrandTeal
import com.unidown.app.ui.theme.ErrorRed
import com.unidown.app.R
import kotlinx.coroutines.launch
import java.io.File

private data class PendingAskRequest(
    val info: DownloadInfoModel,
    val link: MediaLink,
    val subtitleUrl: String?,
    val subtitleLang: String?,
    val saveToVault: Boolean,
    val clipStartSec: Double?,
    val clipEndSec: Double?
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    sharedIncomingUrl: String?,
    onClearSharedUrl: () -> Unit,
    onNavigateToDownloads: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val extractor = remember { MediaExtractorEngine(context.applicationContext) }
    val igExtractor = remember { InstagramExtractor(context.applicationContext) }
    val prefs = UniDownApp.instance.prefs
    val customApiUrl by prefs.customExtractorUrl.collectAsState()
    val pathMode by prefs.downloadPathMode.collectAsState()
    val clipboardPromptEnabled by prefs.clipboardPromptEnabled.collectAsState()
    val screenPrivacyEnabled by prefs.screenPrivacyEnabled.collectAsState()
    val searchHistoryEnabled by prefs.searchHistoryEnabled.collectAsState()
    val searchHistory by prefs.searchHistory.collectAsState()
    val engineInitState by YtDlpManager.initState.collectAsState()
    val dao = remember { UniDownApp.instance.database.downloadDao() }
    val allDownloads by dao.observeAll().collectAsState(initial = emptyList())

    var query by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var extractionStage by remember { mutableStateOf<String?>(null) }
    var playlistMode by remember { mutableStateOf(false) }
    var playlistEntries by remember { mutableStateOf<List<PlaylistEntry>?>(null) }
    var keywordResults by remember { mutableStateOf<List<PlaylistEntry>?>(null) }
    var clipboardBannerUrl by remember { mutableStateOf<String?>(null) }
    var dismissedClipboardUrl by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var needsIgLogin by remember { mutableStateOf(false) }
    var needsCookieUrl by remember { mutableStateOf<String?>(null) }
    var extractedInfo by remember { mutableStateOf<DownloadInfoModel?>(null) }
    var profileBrowserUser by remember { mutableStateOf<String?>(null) }
    var pendingAskLink by remember { mutableStateOf<PendingAskRequest?>(null) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, clipboardPromptEnabled, screenPrivacyEnabled) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && clipboardPromptEnabled && !screenPrivacyEnabled) {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val primary = cm.primaryClip
                val clip = if (primary != null && primary.itemCount > 0) primary.getItemAt(0)?.text?.toString().orEmpty() else ""
                val found = Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE).find(clip)?.value
                clipboardBannerUrl = if (!found.isNullOrBlank() && found != query && found != dismissedClipboardUrl) found else null
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun triggerSearch(rawTarget: String) {
        val urlMatch = Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE).find(rawTarget)?.value
        val cleaned = urlMatch?.let { com.unidown.app.engine.extractor.UrlSanitizer.cleanUrl(it) } ?: rawTarget.trim()
        if (cleaned.isBlank() || isLoading) return
        if (cleaned != query) query = cleaned
        clipboardBannerUrl = null

        val igParsed = InstagramExtractor.parseInput(cleaned)
        if (igParsed?.kind == IgUrlKind.PROFILE && !igParsed.username.isNullOrBlank()) {
            errorMessage = null
            needsIgLogin = false
            needsCookieUrl = null
            profileBrowserUser = igParsed.username
            return
        }

        val isUrlLike = urlMatch != null || cleaned.contains('.')
        if (!isUrlLike && igParsed == null) {
            // Plain keyword search -> yt-dlp ytsearch10
            scope.launch {
                isLoading = true
                extractionStage = "Searching YouTube…"
                errorMessage = null
                needsIgLogin = false
                needsCookieUrl = null
                val res = extractor.searchKeywords(cleaned)
                isLoading = false
                extractionStage = null
                res.onSuccess { list ->
                    keywordResults = list
                }.onFailure { err ->
                    errorMessage = err.message ?: context.getString(R.string.no_links_found)
                }
            }
            return
        }

        prefs.addSearchHistory(cleaned)
        scope.launch {
            isLoading = true
            errorMessage = null
            needsIgLogin = false
            needsCookieUrl = null
            if (playlistMode) {
                extractionStage = "Loading playlist entries…"
                val plRes = extractor.extractPlaylist(cleaned)
                isLoading = false
                extractionStage = null
                plRes.onSuccess { entries ->
                    playlistEntries = entries
                }.onFailure { err ->
                    errorMessage = err.message ?: "No playlist entries found"
                }
            } else {
                extractionStage = "Resolving link & formats…"
                val result = extractor.extract(cleaned, customApiUrl)
                isLoading = false
                extractionStage = null
                result.onSuccess { info ->
                    extractedInfo = info
                }.onFailure { err ->
                    needsIgLogin = err is InstagramLoginRequiredException
                    needsCookieUrl = (err as? SiteCookieRequiredException)?.targetUrl
                    errorMessage = err.message ?: context.getString(R.string.no_links_found)
                }
            }
        }
    }

    val igLoginLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == android.app.Activity.RESULT_OK && query.isNotBlank()) {
            triggerSearch(query)
        }
    }

    val cookiePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == android.app.Activity.RESULT_OK && query.isNotBlank()) {
            triggerSearch(query)
        }
    }

    LaunchedEffect(sharedIncomingUrl) {
        if (!sharedIncomingUrl.isNullOrBlank()) {
            query = sharedIncomingUrl
            onClearSharedUrl()
            triggerSearch(sharedIncomingUrl)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(12.dp))

        // Brand Logo & Header (mirrors SearchScreen)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Image(
                painter = painterResource(R.drawable.ic_unidown_badge),
                contentDescription = null,
                modifier = Modifier.size(40.dp)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = stringResource(R.string.search_title),
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground
            )
        }

        Spacer(Modifier.height(24.dp))

        AnimatedVisibility(visible = clipboardBannerUrl != null && !screenPrivacyEnabled) {
            clipboardBannerUrl?.let { clipUrl ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = BrandTeal.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, BrandTeal.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.ContentPasteGo, contentDescription = null, tint = BrandTeal)
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.copied_url_detected), style = MaterialTheme.typography.labelLarge, color = BrandTeal)
                            Text(clipUrl, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = {
                            clipboardBannerUrl = null
                            triggerSearch(clipUrl)
                        }) { Text(stringResource(R.string.extract), color = BrandTeal, fontWeight = FontWeight.Bold) }
                        IconButton(onClick = {
                            dismissedClipboardUrl = clipUrl
                            clipboardBannerUrl = null
                        }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "Dismiss", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }

        // Search URL Input Card
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            shadowElevation = 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it; errorMessage = null },
                    placeholder = { Text(stringResource(R.string.search_hint_v2)) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { triggerSearch(query) }),
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear")
                            }
                        }
                    }
                )

                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val primary = cm.primaryClip
                            val clip = if (primary != null && primary.itemCount > 0) primary.getItemAt(0)?.coerceToText(context)?.toString().orEmpty() else ""
                            if (clip.isNotBlank()) {
                                query = clip
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.paste))
                    }

                    Button(
                        onClick = { triggerSearch(query) },
                        enabled = query.isNotBlank() && !isLoading,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = BrandTeal),
                        modifier = Modifier.weight(1.3f)
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                        } else {
                            Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.go), color = Color.White)
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = playlistMode,
                onClick = { playlistMode = !playlistMode },
                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.PlaylistPlay, contentDescription = null, modifier = Modifier.size(18.dp)) },
                label = { Text(stringResource(if (playlistMode) R.string.playlist_mode_on else R.string.playlist_mode)) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = BrandTeal,
                    selectedLabelColor = Color.White
                )
            )
            AssistChip(
                onClick = {
                    context.startActivity(
                        Intent(context, SiteCookieLoginActivity::class.java)
                            .putExtra(SiteCookieLoginActivity.EXTRA_START_URL, "https://www.youtube.com")
                    )
                },
                leadingIcon = { Icon(Icons.Rounded.Radar, contentDescription = null, modifier = Modifier.size(18.dp), tint = BrandTeal) },
                label = { Text(stringResource(R.string.sniffer_browser_btn)) }
            )
        }

        if (searchHistoryEnabled && !screenPrivacyEnabled && searchHistory.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.recent_links),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = { prefs.clearSearchHistory() },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                ) {
                    Text(stringResource(R.string.clear), style = MaterialTheme.typography.labelMedium, color = BrandTeal)
                }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                items(searchHistory) { pastUrl ->
                    AssistChip(
                        onClick = { triggerSearch(pastUrl) },
                        label = {
                            Text(
                                pastUrl.removePrefix("https://").removePrefix("http://").take(28),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingIcon = { Icon(Icons.Rounded.History, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        Text(
            text = stringResource(R.string.quick_direct_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 8.dp)
        )

        AnimatedVisibility(
            visible = isLoading,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(24.dp))
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp)),
                    color = BrandTeal
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (engineInitState == EngineInitState.UNPACKING) {
                        stringResource(R.string.preparing_engine)
                    } else {
                        extractionStage ?: stringResource(R.string.extracting)
                    },
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }

        AnimatedVisibility(
            visible = errorMessage != null,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(16.dp))
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = ErrorRed.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, ErrorRed.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = ErrorRed)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = errorMessage.orEmpty(),
                                color = ErrorRed,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        if (needsIgLogin) {
                            Spacer(Modifier.height(10.dp))
                            Button(
                                onClick = {
                                    igLoginLauncher.launch(Intent(context, InstagramLoginActivity::class.java))
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = BrandTeal),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.Login, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.ig_login), color = Color.White)
                            }
                        } else if (!needsCookieUrl.isNullOrBlank()) {
                            Spacer(Modifier.height(10.dp))
                            Button(
                                onClick = {
                                    val i = Intent(context, SiteCookieLoginActivity::class.java)
                                        .putExtra(SiteCookieLoginActivity.EXTRA_START_URL, needsCookieUrl)
                                    cookiePickerLauncher.launch(i)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = BrandTeal),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Rounded.Cookie, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.sign_in_cookie_picker), color = Color.White)
                            }
                        } else if (query.isNotBlank()) {
                            Spacer(Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        isLoading = true
                                        YtDlpManager.update(context.applicationContext)
                                        isLoading = false
                                        triggerSearch(query)
                                    }
                                },
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Rounded.SystemUpdateAlt, contentDescription = null, tint = BrandTeal, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Update yt-dlp & Retry", color = BrandTeal)
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        val activeList = remember(allDownloads) {
            allDownloads.filter {
                it.status in setOf(DownloadStatus.DOWNLOADING, DownloadStatus.MERGING, DownloadStatus.QUEUED)
            }
        }
        val recentCompleted = remember(allDownloads) {
            allDownloads.filter { it.status == DownloadStatus.COMPLETED }.take(3)
        }

        if (activeList.isNotEmpty()) {
            val top = activeList.first()
            val progress = if (top.totalBytes > 0L) (top.downloadedBytes.toFloat() / top.totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, BrandTeal.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { onNavigateToDownloads() }
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(56.dp, 38.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(BrandTeal.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            if (!top.thumbnailUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = top.thumbnailUrl,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(Icons.Rounded.Downloading, contentDescription = null, tint = BrandTeal, modifier = Modifier.size(20.dp))
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = top.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val telemetry = buildString {
                                append(top.site)
                                if (top.status == DownloadStatus.MERGING) append(" · Merging…")
                                else if (top.speedBytesPerSec > 0L) {
                                    append(" · ${FormatUtils.formatBytes(top.speedBytesPerSec)}/s")
                                    val eta = FormatUtils.formatEta(top.etaMillis)
                                    if (eta.isNotEmpty()) append(" · $eta")
                                } else if (top.status == DownloadStatus.QUEUED) {
                                    append(" · Queued")
                                }
                            }
                            Text(
                                text = telemetry,
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = BrandTeal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (activeList.size > 1) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = BrandTeal.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    text = "+${activeList.size - 1}",
                                    color = BrandTeal,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                )
                            }
                        } else {
                            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    if (top.status == DownloadStatus.MERGING || top.totalBytes <= 0L) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = BrandTeal
                        )
                    } else {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = BrandTeal
                        )
                    }
                }
            }
        } else if (recentCompleted.isNotEmpty()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Recent Downloads",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TextButton(
                        onClick = onNavigateToDownloads,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) {
                        Text("View all", color = BrandTeal, style = MaterialTheme.typography.labelMedium)
                    }
                }
                Spacer(Modifier.height(4.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    recentCompleted.forEach { item ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    if (item.outputFilePath.startsWith("content://")) {
                                        onNavigateToDownloads()
                                    } else {
                                        val f = File(item.outputFilePath)
                                        if (f.exists()) FormatUtils.openFileWithBuiltInViewer(context, f)
                                        else onNavigateToDownloads()
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp, 34.dp)
                                        .clip(RoundedCornerShape(8.dp))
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
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = BrandTeal
                                        )
                                    }
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${item.site} · ${FormatUtils.formatBytes(item.totalBytes.coerceAtLeast(item.downloadedBytes))}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = BrandTeal, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
            }
        } else {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { onNavigateToDownloads() }
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(BrandTeal.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.DownloadDone, contentDescription = null, tint = BrandTeal, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.nav_downloads),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (customApiUrl.isBlank()) "Supports YouTube, TikTok, Instagram, X, HLS & direct files" else "Custom Extractor Connected",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    // Keyword Search Results Sheet
    keywordResults?.let { results ->
        ModalBottomSheet(
            onDismissRequest = { keywordResults = null },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) {
                Text(
                    text = stringResource(R.string.search_results_title, results.size),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(10.dp))
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.heightIn(max = 380.dp)
                ) {
                    items(results) { entry ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    keywordResults = null
                                    triggerSearch(entry.url)
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.PlayCircle, contentDescription = null, tint = BrandTeal)
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(entry.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                    if (entry.durationSec > 0) {
                                        Text(
                                            FormatUtils.formatDuration(entry.durationSec.toDouble()),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Icon(Icons.Rounded.ChevronRight, contentDescription = null)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // Playlist Batch Selection Sheet
    playlistEntries?.let { entries ->
        var selectedUrls by remember(entries) { mutableStateOf(entries.map { it.url }.toSet()) }
        var batchQuality by remember(entries) { mutableStateOf("") }
        ModalBottomSheet(
            onDismissRequest = { playlistEntries = null },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "Playlist (${entries.size} items)",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = {
                        selectedUrls = if (selectedUrls.size == entries.size) emptySet() else entries.map { it.url }.toSet()
                    }) {
                        Text(if (selectedUrls.size == entries.size) "None" else "All", color = BrandTeal)
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val opts = listOf("" to "Default", "BEST" to "Best", "1080" to "1080p", "720" to "720p", "AUDIO" to "Audio")
                    items(opts) { (code, label) ->
                        FilterChip(
                            selected = batchQuality == code,
                            onClick = { batchQuality = code },
                            label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = BrandTeal, selectedLabelColor = Color.White)
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.heightIn(max = 320.dp)
                ) {
                    items(entries) { entry ->
                        val checked = selectedUrls.contains(entry.url)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    selectedUrls = if (checked) selectedUrls - entry.url else selectedUrls + entry.url
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = {
                                    selectedUrls = if (checked) selectedUrls - entry.url else selectedUrls + entry.url
                                },
                                colors = CheckboxDefaults.colors(checkedColor = BrandTeal)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(entry.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                if (entry.durationSec > 0) {
                                    Text(FormatUtils.formatDuration(entry.durationSec.toDouble()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = {
                        selectedUrls.forEach { target ->
                            DownloadService.enqueueQuickUrl(context, target, batchQuality.ifBlank { null })
                        }
                        Toast.makeText(context, "Queued ${selectedUrls.size} playlist items", Toast.LENGTH_SHORT).show()
                        playlistEntries = null
                        onNavigateToDownloads()
                    },
                    enabled = selectedUrls.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(containerColor = BrandTeal),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Download Selected (${selectedUrls.size})", color = Color.White)
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // Quality & Format Selection Bottom Sheet
    extractedInfo?.let { info ->
        var subTracks by remember(info.url) { mutableStateOf(info.subtitles) }
        var selectedSub by remember(info.url) { mutableStateOf<SubtitleTrack?>(null) }
        var loadingSubs by remember(info.url) { mutableStateOf(false) }
        var saveToVault by remember(info.url) { mutableStateOf(false) }
        var showClipInputs by remember(info.url) { mutableStateOf(false) }
        var clipStartText by remember(info.url) { mutableStateOf("") }
        var clipEndText by remember(info.url) { mutableStateOf("") }
        val audioExts = remember { setOf("mp3", "m4a", "opus", "ogg", "wav", "flac", "aac") }
        val videoLinks = remember(info.links) {
            info.links.filter { !it.isAudioOnly && it.extension.lowercase() !in audioExts }
        }
        val audioLinks = remember(info.links, videoLinks) {
            info.links.filter { it !in videoLinks }
        }
        var selectedTab by remember(info.url) {
            mutableIntStateOf(if (videoLinks.isNotEmpty()) 0 else 1)
        }
        val displayedLinks = remember(selectedTab, videoLinks, audioLinks, info.links) {
            if (videoLinks.isNotEmpty() && audioLinks.isNotEmpty()) {
                if (selectedTab == 0) videoLinks else audioLinks
            } else {
                info.links
            }
        }

        ModalBottomSheet(
            onDismissRequest = { extractedInfo = null },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!info.thumbnail.isNullOrBlank()) {
                        Box(
                            modifier = Modifier
                                .size(width = 96.dp, height = 60.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            AsyncImage(
                                model = info.thumbnail,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            info.durationSec?.takeIf { it > 0L }?.let { dur ->
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = Color.Black.copy(alpha = 0.76f),
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(4.dp)
                                ) {
                                    Text(
                                        text = FormatUtils.formatDuration(dur.toDouble()),
                                        color = Color.White,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = info.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = BrandTeal.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    text = info.site,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = BrandTeal,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                            if (info.username.isNotBlank()) {
                                Text(
                                    text = info.username,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.select_quality),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (info.site.equals("Instagram", ignoreCase = true) && info.links.size > 1) {
                        Button(
                            onClick = {
                                scope.launch {
                                    info.links.forEachIndexed { idx, lk ->
                                        DownloadService.enqueue(
                                            context,
                                            info.copy(title = "${info.title}_${idx + 1}"),
                                            lk
                                        )
                                    }
                                    Toast.makeText(context, "Queued ${info.links.size} items", Toast.LENGTH_SHORT).show()
                                    extractedInfo = null
                                    onNavigateToDownloads()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = BrandTeal),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text("Download All (${info.links.size})", color = Color.White, fontSize = 12.sp)
                        }
                    }
                }

                if (videoLinks.isNotEmpty() && audioLinks.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                            colors = SegmentedButtonDefaults.colors(
                                activeContainerColor = BrandTeal.copy(alpha = 0.16f),
                                activeContentColor = BrandTeal
                            )
                        ) {
                            Text("Video (${videoLinks.size})")
                        }
                        SegmentedButton(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                            colors = SegmentedButtonDefaults.colors(
                                activeContainerColor = BrandTeal.copy(alpha = 0.16f),
                                activeContentColor = BrandTeal
                            )
                        ) {
                            Text("Audio (${audioLinks.size})")
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))

                // Direct-to-Vault & Clip Range Quick Toggles
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = saveToVault,
                        onClick = { saveToVault = !saveToVault },
                        leadingIcon = { Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text(stringResource(R.string.save_to_vault_direct)) },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = BrandTeal, selectedLabelColor = Color.White)
                    )
                    FilterChip(
                        selected = showClipInputs,
                        onClick = { showClipInputs = !showClipInputs },
                        leadingIcon = { Icon(Icons.Rounded.ContentCut, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text(stringResource(R.string.clip_range_label)) },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = BrandTeal, selectedLabelColor = Color.White)
                    )
                }
                if (showClipInputs) {
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = clipStartText,
                            onValueChange = { clipStartText = it },
                            placeholder = { Text(stringResource(R.string.clip_start_hint)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = clipEndText,
                            onValueChange = { clipEndText = it },
                            placeholder = { Text(stringResource(R.string.clip_end_hint)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))

                // Subtitles Picker Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Rounded.Subtitles, contentDescription = null, tint = BrandTeal, modifier = Modifier.size(18.dp))
                    if (subTracks.isEmpty()) {
                        Text(
                            if (loadingSubs) stringResource(R.string.loading_subtitles) else "Subtitles: ${if (prefs.autoDownloadSubtitles.value) "Auto (${prefs.preferredSubtitleLang.value})" else "None"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            enabled = !loadingSubs,
                            onClick = {
                                scope.launch {
                                    loadingSubs = true
                                    subTracks = extractor.extractSubtitles(info.url)
                                    loadingSubs = false
                                    if (subTracks.isEmpty()) {
                                        Toast.makeText(context, R.string.no_subtitles_found, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        ) { Text(stringResource(R.string.load_tracks), color = BrandTeal) }
                    } else {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                            item {
                                FilterChip(
                                    selected = selectedSub == null,
                                    onClick = { selectedSub = null },
                                    label = { Text("None") }
                                )
                            }
                            items(subTracks) { sub ->
                                FilterChip(
                                    selected = selectedSub == sub,
                                    onClick = { selectedSub = sub },
                                    label = { Text("${sub.lang} (${sub.ext})") },
                                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = BrandTeal, selectedLabelColor = Color.White)
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.heightIn(max = 340.dp)
                ) {
                    val preferredKey = UniDownApp.instance.prefs.preferredQuality.value
                    val preferredLink = DownloadService.selectPreferredLink(displayedLinks, preferredKey)
                    items(displayedLinks) { link ->
                        val isPreferred = link == preferredLink
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            border = if (isPreferred) BorderStroke(1.5.dp, BrandTeal) else null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    val sSec = if (showClipInputs) com.unidown.app.ui.share.ShareSheetActivity.parseTimestampToSec(clipStartText) else null
                                    val eSec = if (showClipInputs) com.unidown.app.ui.share.ShareSheetActivity.parseTimestampToSec(clipEndText) else null
                                    if (pathMode == DownloadPathMode.BY_ASKING_ME) {
                                        pendingAskLink = PendingAskRequest(
                                            info = info,
                                            link = link,
                                            subtitleUrl = selectedSub?.url,
                                            subtitleLang = selectedSub?.lang,
                                            saveToVault = saveToVault,
                                            clipStartSec = sSec,
                                            clipEndSec = eSec
                                        )
                                        extractedInfo = null
                                    } else {
                                        scope.launch {
                                            DownloadService.enqueue(
                                                context,
                                                info,
                                                link,
                                                subtitleUrl = selectedSub?.url,
                                                subtitleLang = selectedSub?.lang,
                                                saveToVault = saveToVault,
                                                clipStartSec = sSec,
                                                clipEndSec = eSec
                                            )
                                            Toast.makeText(context, R.string.link_added, Toast.LENGTH_SHORT).show()
                                            extractedInfo = null
                                            onNavigateToDownloads()
                                        }
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = BrandTeal,
                                ) {
                                    Text(
                                        text = link.extension.uppercase(),
                                        color = Color.White,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = link.quality ?: "Original",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val metaTags = buildList {
                                        link.vcodec?.let { add(it) }
                                        link.acodec?.let { add(it) }
                                        when (link.hasWatermark) {
                                            false -> add("No Watermark")
                                            true -> add("Watermark")
                                            null -> Unit
                                        }
                                    }
                                    if (metaTags.isNotEmpty()) {
                                        Spacer(Modifier.height(4.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                            metaTags.forEach { tag ->
                                                val isNoWatermark = tag == "No Watermark"
                                                val isWatermark = tag == "Watermark"
                                                Surface(
                                                    shape = RoundedCornerShape(5.dp),
                                                    color = when {
                                                        isNoWatermark -> BrandTeal.copy(alpha = 0.14f)
                                                        isWatermark -> com.unidown.app.ui.theme.WarningOrange.copy(alpha = 0.14f)
                                                        else -> MaterialTheme.colorScheme.surfaceContainerHigh
                                                    }
                                                ) {
                                                    Text(
                                                        text = tag,
                                                        fontSize = 10.sp,
                                                        fontWeight = if (isNoWatermark) FontWeight.SemiBold else FontWeight.Normal,
                                                        color = when {
                                                            isNoWatermark -> BrandTeal
                                                            isWatermark -> com.unidown.app.ui.theme.WarningOrange
                                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                        },
                                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    link.sizeBytes?.let { sz ->
                                        Text(
                                            text = FormatUtils.formatBytes(sz),
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontWeight = FontWeight.Medium,
                                                fontFeatureSettings = "tnum"
                                            ),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    Icon(Icons.Rounded.Download, contentDescription = null, tint = BrandTeal)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }

    // "Ask Me" Folder Picker Dialog
    pendingAskLink?.let { req ->
        val rootDir = remember { File(context.getExternalFilesDir(null), "UniDownFiles").apply { mkdirs() } }
        val folders = remember(rootDir) {
            listOf(rootDir) + rootDir.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }.orEmpty()
        }
        AlertDialog(
            onDismissRequest = { pendingAskLink = null },
            title = { Text(stringResource(R.string.download_path_mode)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    folders.forEach { folder ->
                        val label = if (folder == rootDir) stringResource(R.string.path_my_files) else folder.name
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    scope.launch {
                                        DownloadService.enqueue(
                                            context = context,
                                            info = req.info,
                                            link = req.link,
                                            customTargetDir = folder,
                                            subtitleUrl = req.subtitleUrl,
                                            subtitleLang = req.subtitleLang,
                                            saveToVault = req.saveToVault,
                                            clipStartSec = req.clipStartSec,
                                            clipEndSec = req.clipEndSec
                                        )
                                        Toast.makeText(context, R.string.link_added, Toast.LENGTH_SHORT).show()
                                        pendingAskLink = null
                                        onNavigateToDownloads()
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.Folder, contentDescription = null, tint = BrandTeal)
                                Spacer(Modifier.width(10.dp))
                                Text(label, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pendingAskLink = null }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    profileBrowserUser?.let { igUser ->
        InstagramProfileDialog(
            username = igUser,
            extractor = igExtractor,
            onDismiss = { profileBrowserUser = null },
            onStoriesLoaded = { storiesInfo -> extractedInfo = storiesInfo },
            onNavigateToDownloads = onNavigateToDownloads
        )
    }
}
