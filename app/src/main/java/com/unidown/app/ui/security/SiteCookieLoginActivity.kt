package com.unidown.app.ui.security

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.unidown.app.R
import com.unidown.app.UniDownApp
import com.unidown.app.data.model.DownloadInfoModel
import com.unidown.app.data.model.MediaLink
import com.unidown.app.data.model.MediaUrl
import com.unidown.app.data.model.UrlRequest
import com.unidown.app.engine.downloader.DownloadService
import com.unidown.app.engine.instagram.InstagramSessionStore
import com.unidown.app.engine.security.SiteCookieStore
import com.unidown.app.ui.share.ShareSheetActivity
import com.unidown.app.ui.theme.BrandTeal
import com.unidown.app.ui.theme.UniDownTheme
import kotlinx.coroutines.launch

/**
 * Ephemeral, privacy-hardened in-app Sniffer Browser & Cookie Picker:
 * - FLAG_SECURE prevents screenshots while signing in
 * - Blocks known ad/tracker domains in `shouldInterceptRequest`
 * - Captures live `.m3u8`/`.mpd`/`.mp4`/audio streams via network interception + DOM scan
 * - Clears all WebView cookies, WebStorage, form data, and history on exit
 * - Saves captured cookies into AES-256-GCM Keystore storage (`SiteCookieStore` + `InstagramSessionStore`)
 */
class SiteCookieLoginActivity : ComponentActivity() {

    private var webViewRef: WebView? = null
    private var pageLoading by mutableStateOf(true)
    private var loadProgress by mutableIntStateOf(0)
    private var canGoBack by mutableStateOf(false)
    private var canGoForward by mutableStateOf(false)
    private var desktopMode by mutableStateOf(false)
    private var currentUrl by mutableStateOf(DEFAULT_URL)
    private val sniffedStreams = mutableStateListOf<SniffedStream>()

    @Volatile
    private var activePageUrl: String = DEFAULT_URL

    @Volatile
    private var activePageTitle: String = ""

    @Volatile
    private var activeUserAgent: String = MOBILE_UA

    data class SniffedStream(
        val url: String,
        val ext: String,
        val referer: String,
        val title: String
    )

    private inner class DomStreamBridge {
        @JavascriptInterface
        fun onMediaFound(rawUrl: String?, pageTitle: String?) {
            val url = normalizeSniffedUrl(rawUrl?.trim().orEmpty())
            if (url.isBlank() || url.startsWith("blob:", true) || url.startsWith("data:", true)) return
            if (isMediaSegmentUrl(url)) return
            val ext = detectStreamExtension(url) ?: return
            val title = pageTitle?.trim().orEmpty().ifBlank { activePageTitle }
            val ref = activePageUrl
            runOnUiThread {
                addStreamIfNew(SniffedStream(url, ext, ref, title))
            }
        }
    }

    private fun addStreamIfNew(stream: SniffedStream) {
        if (sniffedStreams.none { it.url == stream.url }) {
            sniffedStreams.add(0, stream)
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)

        val startUrl = intent.getStringExtra(EXTRA_START_URL)?.takeIf { it.isNotBlank() }
        if (startUrl != null) currentUrl = startUrl
        activePageUrl = currentUrl

        val cookieStore = SiteCookieStore(this)
        val igStore = InstagramSessionStore(this)
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.removeAllCookies(null)
        cm.flush()

        val themeMode = UniDownApp.instance.prefs.themeMode.value
        val language = UniDownApp.instance.prefs.language.value

        setContent {
            UniDownTheme(themeMode = themeMode, languageCode = language) {
                val scope = rememberCoroutineScope()
                val focusManager = LocalFocusManager.current
                var urlInput by remember { mutableStateOf(currentUrl) }
                var isUrlFocused by remember { mutableStateOf(false) }
                var showStreamsSheet by remember { mutableStateOf(false) }
                var showPresets by remember { mutableStateOf(false) }
                var showMoreMenu by remember { mutableStateOf(false) }

                LaunchedEffect(currentUrl, isUrlFocused) {
                    if (!isUrlFocused) {
                        urlInput = currentUrl
                    }
                }

                BackHandler(enabled = canGoBack) {
                    webViewRef?.goBack()
                }

                val presets = remember {
                    listOf(
                        "YouTube" to "https://m.youtube.com",
                        "Instagram" to "https://www.instagram.com/accounts/login/",
                        "X / Twitter" to "https://x.com/i/flow/login",
                        "TikTok" to "https://www.tiktok.com/login",
                        "Facebook" to "https://m.facebook.com/login/"
                    )
                }

                fun navigateTo(raw: String) {
                    val trimmed = raw.trim()
                    if (trimmed.isBlank()) return
                    val normalized = when {
                        trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true) -> trimmed
                        trimmed.contains('.') && !trimmed.contains(' ') -> "https://$trimmed"
                        else -> "https://duckduckgo.com/?q=${Uri.encode(trimmed)}"
                    }
                    currentUrl = normalized
                    activePageUrl = normalized
                    urlInput = normalized
                    focusManager.clearFocus()
                    webViewRef?.loadUrl(normalized)
                }

                Scaffold(
                    topBar = {
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            tonalElevation = 2.dp
                        ) {
                            Column(modifier = Modifier.statusBarsPadding()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 6.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    IconButton(
                                        onClick = { finish() },
                                        modifier = Modifier.size(38.dp)
                                    ) {
                                        Icon(Icons.Rounded.Close, contentDescription = "Close")
                                    }

                                    // Compact Omnibox
                                    Surface(
                                        shape = RoundedCornerShape(22.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(40.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 10.dp)
                                        ) {
                                            Icon(
                                                if (currentUrl.startsWith("https://", true)) Icons.Rounded.Lock else Icons.Rounded.Public,
                                                contentDescription = null,
                                                tint = if (currentUrl.startsWith("https://", true)) BrandTeal else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Box(
                                                modifier = Modifier.weight(1f),
                                                contentAlignment = Alignment.CenterStart
                                            ) {
                                                BasicTextField(
                                                    value = urlInput,
                                                    onValueChange = { urlInput = it },
                                                    singleLine = true,
                                                    textStyle = TextStyle(
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        fontSize = 13.sp
                                                    ),
                                                    cursorBrush = SolidColor(BrandTeal),
                                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                                    keyboardActions = KeyboardActions(onGo = { navigateTo(urlInput) }),
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .onFocusChanged { isUrlFocused = it.isFocused }
                                                )
                                            }
                                            if (isUrlFocused && urlInput.isNotEmpty()) {
                                                IconButton(
                                                    onClick = { urlInput = "" },
                                                    modifier = Modifier.size(28.dp)
                                                ) {
                                                    Icon(Icons.Rounded.Cancel, contentDescription = "Clear", modifier = Modifier.size(16.dp))
                                                }
                                            } else {
                                                IconButton(
                                                    onClick = {
                                                        if (pageLoading) webViewRef?.stopLoading()
                                                        else webViewRef?.reload()
                                                    },
                                                    modifier = Modifier.size(28.dp)
                                                ) {
                                                    Icon(
                                                        if (pageLoading) Icons.Rounded.Close else Icons.Rounded.Refresh,
                                                        contentDescription = if (pageLoading) "Stop" else "Reload",
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    Spacer(Modifier.width(6.dp))

                                    FilledTonalButton(
                                        onClick = { captureAndFinish(cm, cookieStore, igStore) },
                                        colors = ButtonDefaults.filledTonalButtonColors(
                                            containerColor = BrandTeal,
                                            contentColor = Color.White
                                        ),
                                        shape = RoundedCornerShape(18.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                        modifier = Modifier.height(36.dp)
                                    ) {
                                        Icon(Icons.Rounded.Cookie, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(stringResource(R.string.capture_cookies_btn), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    }

                                    Box {
                                        IconButton(
                                            onClick = { showMoreMenu = true },
                                            modifier = Modifier.size(36.dp)
                                        ) {
                                            Icon(Icons.Rounded.MoreVert, contentDescription = "Browser menu")
                                        }
                                        DropdownMenu(
                                            expanded = showMoreMenu,
                                            onDismissRequest = { showMoreMenu = false }
                                        ) {
                                            DropdownMenuItem(
                                                text = { Text(if (desktopMode) "Desktop Site (On)" else "Desktop Site (Off)") },
                                                leadingIcon = {
                                                    Icon(
                                                        if (desktopMode) Icons.Rounded.CheckBox else Icons.Rounded.DesktopWindows,
                                                        contentDescription = null,
                                                        tint = if (desktopMode) BrandTeal else LocalContentColor.current
                                                    )
                                                },
                                                onClick = {
                                                    showMoreMenu = false
                                                    desktopMode = !desktopMode
                                                    val ua = if (desktopMode) DESKTOP_UA else MOBILE_UA
                                                    activeUserAgent = ua
                                                    webViewRef?.settings?.userAgentString = ua
                                                    webViewRef?.reload()
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text(if (showPresets) "Hide Quick Sites" else "Quick Sign-In Sites") },
                                                leadingIcon = { Icon(Icons.Rounded.Bookmarks, contentDescription = null) },
                                                onClick = {
                                                    showMoreMenu = false
                                                    showPresets = !showPresets
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Extract Page with UNI-Down") },
                                                leadingIcon = { Icon(Icons.Rounded.DownloadForOffline, contentDescription = null, tint = BrandTeal) },
                                                onClick = {
                                                    showMoreMenu = false
                                                    val pageUrl = webViewRef?.url ?: currentUrl
                                                    startActivity(
                                                        Intent(this@SiteCookieLoginActivity, ShareSheetActivity::class.java).apply {
                                                            action = Intent.ACTION_SEND
                                                            type = "text/plain"
                                                            putExtra(Intent.EXTRA_TEXT, pageUrl)
                                                        }
                                                    )
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Clear Cookies & Cache") },
                                                leadingIcon = { Icon(Icons.Rounded.CleaningServices, contentDescription = null) },
                                                onClick = {
                                                    showMoreMenu = false
                                                    cm.removeAllCookies(null)
                                                    cm.flush()
                                                    WebStorage.getInstance().deleteAllData()
                                                    webViewRef?.clearCache(true)
                                                    Toast.makeText(this@SiteCookieLoginActivity, "Browser cookies & cache cleared", Toast.LENGTH_SHORT).show()
                                                }
                                            )
                                        }
                                    }
                                }

                                AnimatedVisibility(
                                    visible = showPresets,
                                    enter = expandVertically(tween(180)) + fadeIn(tween(150)),
                                    exit = shrinkVertically(tween(160)) + fadeOut(tween(140))
                                ) {
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                                    ) {
                                        items(presets) { (label, presetUrl) ->
                                            FilterChip(
                                                selected = currentUrl.contains(cookieStore.normalizeDomain(presetUrl), ignoreCase = true),
                                                onClick = { navigateTo(presetUrl) },
                                                label = { Text(label, fontSize = 12.sp) },
                                                colors = FilterChipDefaults.filterChipColors(
                                                    selectedContainerColor = BrandTeal,
                                                    selectedLabelColor = Color.White
                                                )
                                            )
                                        }
                                    }
                                }

                                if (pageLoading) {
                                    LinearProgressIndicator(
                                        progress = { (loadProgress / 100f).coerceIn(0.05f, 1f) },
                                        modifier = Modifier.fillMaxWidth().height(2.dp),
                                        color = BrandTeal
                                    )
                                }
                            }
                        }
                    },
                    bottomBar = {
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            tonalElevation = 3.dp
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .navigationBarsPadding()
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = { webViewRef?.goBack() },
                                        enabled = canGoBack
                                    ) {
                                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                                    }
                                    IconButton(
                                        onClick = { webViewRef?.goForward() },
                                        enabled = canGoForward
                                    ) {
                                        Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Forward")
                                    }
                                    IconButton(
                                        onClick = { showPresets = !showPresets }
                                    ) {
                                        Icon(
                                            Icons.Rounded.Bookmarks,
                                            contentDescription = "Sites",
                                            tint = if (showPresets) BrandTeal else LocalContentColor.current
                                        )
                                    }
                                }

                                FilledTonalButton(
                                    onClick = { showStreamsSheet = true },
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = if (sniffedStreams.isNotEmpty()) BrandTeal else MaterialTheme.colorScheme.surfaceVariant,
                                        contentColor = if (sniffedStreams.isNotEmpty()) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                                    ),
                                    shape = RoundedCornerShape(18.dp),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                                ) {
                                    Icon(Icons.Rounded.Radar, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        if (sniffedStreams.isEmpty()) "No streams yet" else "${sniffedStreams.size} streams",
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp
                                    )
                                }
                            }
                        }
                    }
                ) { padding ->
                    AndroidView(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                webViewRef = this
                                settings.apply {
                                    javaScriptEnabled = true
                                    domStorageEnabled = true
                                    mediaPlaybackRequiresUserGesture = false
                                    mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                    userAgentString = activeUserAgent
                                    allowFileAccess = false
                                    allowContentAccess = false
                                    @Suppress("DEPRECATION")
                                    saveFormData = false
                                    @Suppress("DEPRECATION")
                                    savePassword = false
                                }
                                addJavascriptInterface(DomStreamBridge(), "UniDownSniffer")
                                cm.setAcceptThirdPartyCookies(this, true)
                                webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                        loadProgress = newProgress
                                        pageLoading = newProgress in 1..99
                                    }

                                    override fun onReceivedTitle(view: WebView?, title: String?) {
                                        if (!title.isNullOrBlank()) {
                                            activePageTitle = title.trim()
                                        }
                                    }
                                }
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                        val scheme = request?.url?.scheme?.lowercase().orEmpty()
                                        return scheme != "http" && scheme != "https"
                                    }

                                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                        pageLoading = true
                                        canGoBack = view?.canGoBack() == true
                                        canGoForward = view?.canGoForward() == true
                                        if (!url.isNullOrBlank()) {
                                            currentUrl = url
                                            activePageUrl = url
                                        }
                                        view?.evaluateJavascript(DOM_SNIFF_JS, null)
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        pageLoading = false
                                        canGoBack = view?.canGoBack() == true
                                        canGoForward = view?.canGoForward() == true
                                        if (!url.isNullOrBlank()) {
                                            currentUrl = url
                                            activePageUrl = url
                                        }
                                        view?.evaluateJavascript(DOM_SNIFF_JS, null)
                                    }

                                    override fun shouldInterceptRequest(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): WebResourceResponse? {
                                        val reqUrl = request?.url?.toString()
                                        if (!reqUrl.isNullOrBlank()) {
                                            val host = request.url?.host?.lowercase().orEmpty()
                                            if (AD_BLOCK_HOSTS.any { host == it || host.endsWith(".$it") }) {
                                                return WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0)))
                                            }
                                            val accept = request.requestHeaders?.entries
                                                ?.firstOrNull { it.key.equals("Accept", ignoreCase = true) }
                                                ?.value?.lowercase().orEmpty()
                                            val normalizedUrl = normalizeSniffedUrl(reqUrl)
                                            val ext = detectStreamExtension(normalizedUrl) ?: when {
                                                accept.contains("mpegurl") -> "m3u8"
                                                accept.contains("dash+xml") -> "mpd"
                                                else -> null
                                            }
                                            if (ext != null && !isMediaSegmentUrl(normalizedUrl)) {
                                                val ref = activePageUrl
                                                val title = activePageTitle
                                                runOnUiThread {
                                                    addStreamIfNew(SniffedStream(normalizedUrl, ext, ref, title))
                                                }
                                            }
                                        }
                                        return super.shouldInterceptRequest(view, request)
                                    }
                                }
                                loadUrl(currentUrl)
                            }
                        }
                    )
                }

                if (showStreamsSheet) {
                    ModalBottomSheet(
                        onDismissRequest = { showStreamsSheet = false },
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    stringResource(R.string.detected_streams_fmt, sniffedStreams.size),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Row {
                                    TextButton(onClick = { webViewRef?.evaluateJavascript(DOM_SNIFF_JS, null) }) {
                                        Text("Rescan", color = BrandTeal)
                                    }
                                    if (sniffedStreams.isNotEmpty()) {
                                        TextButton(onClick = { sniffedStreams.clear(); showStreamsSheet = false }) {
                                            Text(stringResource(R.string.clear), color = BrandTeal)
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            if (sniffedStreams.isEmpty()) {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        "Play a video on the page to capture its stream.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            } else {
                                LazyColumn(
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.heightIn(max = 380.dp)
                                ) {
                                    items(sniffedStreams, key = { it.url }) { stream ->
                                        val streamHost = remember(stream.url) {
                                            runCatching { Uri.parse(stream.url).host.orEmpty() }.getOrDefault("")
                                        }
                                        val fallbackSeg = remember(stream.url) {
                                            Uri.parse(stream.url).lastPathSegment?.substringBeforeLast('.')?.ifBlank { null }
                                        }
                                        val displayTitle = stream.title.ifBlank {
                                            fallbackSeg ?: cookieStore.normalizeDomain(stream.referer)
                                        }

                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable {
                                                    val streamCookies = cm.getCookie(stream.url).orEmpty()
                                                    val refCookies = cm.getCookie(stream.referer).orEmpty()
                                                    val cookieHdr = streamCookies.ifBlank {
                                                        if (streamHost == Uri.parse(stream.referer).host) refCookies else ""
                                                    }
                                                    val hdrs = buildMap {
                                                        put("Referer", stream.referer)
                                                        put("User-Agent", activeUserAgent)
                                                        if (cookieHdr.isNotBlank()) put("Cookie", cookieHdr)
                                                    }
                                                    val outExt = if (stream.ext == "m3u8" || stream.ext == "mpd") "mp4" else stream.ext
                                                    val info = DownloadInfoModel(
                                                        title = displayTitle,
                                                        site = cookieStore.normalizeDomain(stream.referer),
                                                        url = stream.referer,
                                                        links = listOf(
                                                            MediaLink(
                                                                quality = stream.ext.uppercase(),
                                                                extension = outExt,
                                                                urls = listOf(
                                                                    MediaUrl(
                                                                        url = stream.url,
                                                                        extension = stream.ext,
                                                                        request = UrlRequest(headers = hdrs)
                                                                    )
                                                                )
                                                            )
                                                        )
                                                    )
                                                    scope.launch {
                                                        DownloadService.enqueue(applicationContext, info, info.links.first())
                                                        Toast.makeText(applicationContext, "Added stream to Downloads", Toast.LENGTH_SHORT).show()
                                                        showStreamsSheet = false
                                                    }
                                                }
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(12.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Surface(shape = RoundedCornerShape(8.dp), color = BrandTeal) {
                                                    Text(
                                                        stream.ext.uppercase(),
                                                        color = Color.White,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                    )
                                                }
                                                Spacer(Modifier.width(10.dp))
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        displayTitle,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = FontWeight.SemiBold
                                                    )
                                                    Text(
                                                        streamHost.ifBlank { stream.url },
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                                IconButton(onClick = {
                                                    val clipMgr = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                    clipMgr.setPrimaryClip(ClipData.newPlainText("Stream URL", stream.url))
                                                    Toast.makeText(this@SiteCookieLoginActivity, "Stream URL copied", Toast.LENGTH_SHORT).show()
                                                }) {
                                                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy URL", modifier = Modifier.size(18.dp))
                                                }
                                                Icon(Icons.Rounded.Download, contentDescription = "Download", tint = BrandTeal)
                                            }
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(20.dp))
                        }
                    }
                }
            }
        }
    }

    private fun normalizeSniffedUrl(url: String): String {
        if (url.contains("videoplayback", ignoreCase = true) && url.contains("range=", ignoreCase = true)) {
            return url.replace(Regex("[?&]range=[^&]*"), "").replace("?&", "?").trimEnd('?', '&')
        }
        return url
    }

    private fun isMediaSegmentUrl(url: String): Boolean {
        val clean = url.substringBefore('?').substringBefore('#').lowercase()
        return clean.endsWith(".ts") ||
            clean.endsWith(".m4s") ||
            (clean.endsWith(".aac") && clean.contains("seg")) ||
            clean.contains("/seg-") ||
            clean.contains("/chunk-") ||
            clean.contains("/frag-") ||
            clean.contains("/init-")
    }

    private fun detectStreamExtension(url: String): String? {
        val clean = url.substringBefore('?').substringBefore('#').lowercase()
        val lower = url.lowercase()
        return when {
            clean.endsWith(".m3u8") || lower.contains(".m3u8?") || lower.contains(".m3u8&") || lower.contains("format=m3u8") -> "m3u8"
            clean.endsWith(".mpd") || lower.contains(".mpd?") || lower.contains(".mpd&") || lower.contains("format=mpd") -> "mpd"
            clean.endsWith(".mp4") || lower.contains("mime=video%2fmp4") || lower.contains("mime=video/mp4") -> "mp4"
            clean.endsWith(".webm") || lower.contains("mime=video%2fwebm") || lower.contains("mime=video/webm") -> "webm"
            clean.endsWith(".mov") -> "mov"
            clean.endsWith(".mp3") || lower.contains("mime=audio%2fmpeg") -> "mp3"
            clean.endsWith(".m4a") || lower.contains("mime=audio%2fmp4") || lower.contains("mime=audio/mp4") -> "m4a"
            clean.endsWith(".ogg") || lower.contains("mime=audio%2fogg") -> "ogg"
            clean.endsWith(".flac") -> "flac"
            lower.contains("videoplayback?") -> "mp4"
            else -> null
        }
    }

    private fun captureAndFinish(cm: CookieManager, cookieStore: SiteCookieStore, igStore: InstagramSessionStore) {
        val activeUrl = webViewRef?.url ?: currentUrl
        val cookieStr = cm.getCookie(activeUrl)
        if (cookieStr.isNullOrBlank()) {
            Toast.makeText(this, "No session cookies found yet — sign in first", Toast.LENGTH_SHORT).show()
            return
        }
        cookieStore.saveCookies(activeUrl, cookieStr)
        if (activeUrl.contains("instagram.com", ignoreCase = true)) {
            val map = cookieStr.split(';').mapNotNull {
                val idx = it.indexOf('=')
                if (idx > 0) it.substring(0, idx).trim() to it.substring(idx + 1).trim() else null
            }.toMap()
            val sid = map["sessionid"]
            if (!sid.isNullOrBlank()) {
                igStore.save(sid, map["csrftoken"], map["ds_user_id"])
            }
        }
        cm.flush()
        scrubWebView(webViewRef)
        Toast.makeText(this, "Encrypted cookies saved for ${cookieStore.normalizeDomain(activeUrl)}", Toast.LENGTH_SHORT).show()
        setResult(RESULT_OK)
        finish()
    }

    override fun onDestroy() {
        scrubWebView(webViewRef)
        runCatching {
            val wv = webViewRef
            webViewRef = null
            (wv?.parent as? ViewGroup)?.removeView(wv)
            wv?.destroy()
        }
        super.onDestroy()
    }

    private fun scrubWebView(wv: WebView?) {
        runCatching {
            wv?.stopLoading()
            wv?.clearHistory()
            wv?.clearFormData()
            wv?.clearCache(true)
            CookieManager.getInstance().apply {
                removeAllCookies(null)
                flush()
            }
            WebStorage.getInstance().deleteAllData()
        }
    }

    companion object {
        const val EXTRA_START_URL = "start_url"
        private const val DEFAULT_URL = "https://m.youtube.com"
        private const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private const val DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val DOM_SNIFF_JS =
            "(function(){try{var report=function(u){if(u&&typeof u==='string'&&u.indexOf('http')===0){UniDownSniffer.onMediaFound(u,document.title||'');}};var els=document.querySelectorAll('video,audio,source');for(var i=0;i<els.length;i++){report(els[i].currentSrc||els[i].src);}if(!window.__uniDownHooked){window.__uniDownHooked=true;var origFetch=window.fetch;if(origFetch){window.fetch=function(input){try{report(typeof input==='string'?input:(input&&input.url));}catch(e){}return origFetch.apply(this,arguments);};}var origOpen=XMLHttpRequest.prototype.open;XMLHttpRequest.prototype.open=function(m,u){try{report(u);}catch(e){}return origOpen.apply(this,arguments);};['play','loadedmetadata','loadstart'].forEach(function(ev){document.addEventListener(ev,function(e){var t=e.target;if(t&&(t.currentSrc||t.src)){report(t.currentSrc||t.src);}},true);});}}catch(e){}})();"
        private val AD_BLOCK_HOSTS = setOf(
            "doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "adservice.google.com", "taboola.com", "outbrain.com",
            "popads.net", "adnxs.com", "rubiconproject.com", "pubmatic.com"
        )
    }
}
