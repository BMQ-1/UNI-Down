package com.unidown.app.ui.security

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Bundle
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Cookie
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.unidown.app.UniDownApp
import com.unidown.app.engine.instagram.InstagramSessionStore
import com.unidown.app.engine.security.SiteCookieStore
import com.unidown.app.ui.theme.BrandTeal
import com.unidown.app.ui.theme.UniDownTheme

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

    @OptIn(ExperimentalMaterial3Api::class)
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)

        val startUrl = intent.getStringExtra(EXTRA_START_URL)?.takeIf { it.isNotBlank() }
        if (startUrl != null) currentUrl = startUrl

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
                var urlInput by remember(currentUrl) { mutableStateOf(currentUrl) }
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
                    topBar = {
                        TopAppBar(
                            title = { Text("In-App Cookie Picker") },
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
                                    Text("Capture Cookies", color = Color.White)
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
                                            }
                                        }
                                    }
                                    loadUrl(currentUrl)
                                }
                            }
                        )
                    }
                }
            }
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
        }
    }

    companion object {
        const val EXTRA_START_URL = "start_url"
    }
}
