package com.unidown.app.ui.security

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Bundle
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Cookie
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.unidown.app.UniDownApp
import com.unidown.app.data.model.DownloadInfoModel
import com.unidown.app.data.model.MediaLink
import com.unidown.app.data.model.MediaUrl
import com.unidown.app.data.model.UrlRequest
import com.unidown.app.engine.downloader.DownloadService
import com.unidown.app.engine.instagram.InstagramSessionStore
import com.unidown.app.engine.security.SiteCookieStore
import com.unidown.app.ui.theme.BrandTeal
import com.unidown.app.ui.theme.UniDownTheme
import kotlinx.coroutines.launch

/**
 * Ephemeral, privacy-hardened WebView Cookie Picker for private/authenticated sites.
 * - FLAG_SECURE prevents screenshots while signing in
 * - Clears all WebView cookies, storage, and history on completion/exit
 * - Saves captured cookies into AES-256-GCM Keystore storage (`SiteCookieStore` + `InstagramSessionStore`)
 */
class SiteCookieLoginActivity : ComponentActivity() {

    private var webViewRef: WebView? = null
    private var pageLoading by mutableStateOf(true)
    private var currentUrl by mutableStateOf("https://accounts.google.com/ServiceLogin?service=youtube")
    private val sniffedStreams = mutableStateListOf<SniffedStream>()

    data class SniffedStream(
        val url: String,
        val ext: String,
        val referer: String
    )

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
                var urlInput by remember(currentUrl) { mutableStateOf(currentUrl) }
                var showStreamsSheet by remember { mutableStateOf(false) }
                val presets = remember {
                    listOf(
                        "YouTube" to "https://accounts.google.com/ServiceLogin?service=youtube",
                        "Instagram" to "https://www.instagram.com/accounts/login/",
                        "X / Twitter" to "https://x.com/i/flow/login",
                        "TikTok" to "https://www.tiktok.com/login",
                        "Facebook" to "https://m.facebook.com/login/"
                    )
                }

                Scaffold(
                    floatingActionButton = {
                        if (sniffedStreams.isNotEmpty()) {
                            ExtendedFloatingActionButton(
                                onClick = { showStreamsSheet = true },
                                containerColor = BrandTeal,
                                contentColor = Color.White,
                                icon = { Icon(Icons.Rounded.Radar, contentDescription = null) },
                                text = { Text("${sniffedStreams.size} streams") }
                            )
                        }
                    },
                    topBar = {
                        TopAppBar(
                            title = { Text(stringResource(com.unidown.app.R.string.sniffer_title)) },
                            navigationIcon = {
                                IconButton(onClick = { finish() }) {
                                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                                }
                            },
                            actions = {
                                Button(
                                    onClick = { captureAndFinish(cm, cookieStore, igStore) },
                                    colors = ButtonDefaults.buttonColors(containerColor = BrandTeal),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier.padding(end = 8.dp)
                                ) {
                                    Icon(Icons.Rounded.Cookie, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(com.unidown.app.R.string.capture_cookies_btn), color = Color.White)
                                }
                            }
                        )
                    }
                ) { padding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                    ) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            items(presets) { (label, presetUrl) ->
                                FilterChip(
                                    selected = currentUrl.contains(cookieStore.normalizeDomain(presetUrl), ignoreCase = true),
                                    onClick = {
                                        currentUrl = presetUrl
                                        urlInput = presetUrl
                                        webViewRef?.loadUrl(presetUrl)
                                    },
                                    label = { Text(label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = BrandTeal,
                                        selectedLabelColor = Color.White
                                    )
                                )
                            }
                        }

                        OutlinedTextField(
                            value = urlInput,
                            onValueChange = { urlInput = it },
                            singleLine = true,
                            leadingIcon = { Icon(Icons.Rounded.Lock, contentDescription = null, tint = BrandTeal) },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = {
                                val normalized = if (urlInput.startsWith("http", true)) urlInput else "https://$urlInput"
                                currentUrl = normalized
                                webViewRef?.loadUrl(normalized)
                            }),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                        )

                        if (pageLoading) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = BrandTeal)
                        }

                        AndroidView(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    webViewRef = this
                                    settings.apply {
                                        javaScriptEnabled = true
                                        domStorageEnabled = true
                                        allowFileAccess = false
                                        allowContentAccess = false
                                        @Suppress("DEPRECATION")
                                        saveFormData = false
                                        @Suppress("DEPRECATION")
                                        savePassword = false
                                    }
                                    cm.setAcceptThirdPartyCookies(this, true)
                                    webViewClient = object : WebViewClient() {
                                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                            pageLoading = true
                                            if (!url.isNullOrBlank()) {
                                                currentUrl = url
                                                urlInput = url
                                            }
                                        }

                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            pageLoading = false
                                            if (!url.isNullOrBlank()) {
                                                currentUrl = url
                                                urlInput = url
                                                activePageUrl = url
                                            }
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
                                                val ext = detectStreamExtension(reqUrl)
                                                if (ext != null) {
                                                    val ref = activePageUrl
                                                    runOnUiThread {
                                                        if (sniffedStreams.none { it.url == reqUrl }) {
                                                            sniffedStreams.add(0, SniffedStream(reqUrl, ext, ref))
                                                        }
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
                                Text(stringResource(com.unidown.app.R.string.detected_streams_fmt, sniffedStreams.size), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                TextButton(onClick = { sniffedStreams.clear(); showStreamsSheet = false }) {
                                    Text(stringResource(com.unidown.app.R.string.clear), color = BrandTeal)
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            LazyColumn(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.heightIn(max = 360.dp)
                            ) {
                                items(sniffedStreams) { stream ->
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                val pageCookies = cm.getCookie(stream.referer).orEmpty()
                                                val hdrs = buildMap {
                                                    put("Referer", stream.referer)
                                                    if (pageCookies.isNotBlank()) put("Cookie", pageCookies)
                                                }
                                                val title = android.net.Uri.parse(stream.url).lastPathSegment
                                                    ?.substringBeforeLast('.')?.ifBlank { null }
                                                    ?: cookieStore.normalizeDomain(stream.referer)
                                                val outExt = if (stream.ext == "m3u8" || stream.ext == "mpd") "mp4" else stream.ext
                                                val info = DownloadInfoModel(
                                                    title = title,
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
                                                    Toast.makeText(applicationContext, "Added sniffed stream to Downloads", Toast.LENGTH_SHORT).show()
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
                                            Text(
                                                stream.url,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                style = MaterialTheme.typography.bodySmall,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Icon(Icons.Rounded.Download, contentDescription = null, tint = BrandTeal)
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

    private fun detectStreamExtension(url: String): String? {
        val clean = url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            clean.endsWith(".m3u8") || url.contains(".m3u8", ignoreCase = true) -> "m3u8"
            clean.endsWith(".mpd") || url.contains(".mpd", ignoreCase = true) -> "mpd"
            clean.endsWith(".mp4") -> "mp4"
            clean.endsWith(".webm") -> "webm"
            clean.endsWith(".mp3") -> "mp3"
            clean.endsWith(".m4a") -> "m4a"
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

    @Volatile
    private var activePageUrl: String = ""

    override fun onDestroy() {
        scrubWebView(webViewRef)
        runCatching {
            val wv = webViewRef
            webViewRef = null
            (wv?.parent as? android.view.ViewGroup)?.removeView(wv)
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
            android.webkit.WebStorage.getInstance().deleteAllData()
        }
    }

    companion object {
        const val EXTRA_START_URL = "start_url"
        private val AD_BLOCK_HOSTS = setOf(
            "doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "adservice.google.com", "taboola.com", "outbrain.com",
            "popads.net", "adnxs.com", "rubiconproject.com", "pubmatic.com"
        )
    }
}
