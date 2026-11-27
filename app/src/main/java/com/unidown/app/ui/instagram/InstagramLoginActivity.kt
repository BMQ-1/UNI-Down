package com.unidown.app.ui.instagram

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.unidown.app.UniDownApp
import com.unidown.app.engine.instagram.InstagramSessionStore
import com.unidown.app.ui.theme.BrandTeal
import com.unidown.app.ui.theme.UniDownTheme

/**
 * Privacy-hardened in-app Instagram login WebView:
 * - Prevents screenshots (FLAG_SECURE) during credential entry
 * - Disables local file/content access, form autofill, and cache retention
 * - Captures `sessionid`, `csrftoken`, `ds_user_id` into AES-256-GCM Keystore storage, then wipes WebView history/cache
 */
class InstagramLoginActivity : ComponentActivity() {

    private var pageLoading by mutableStateOf(true)
    private var webViewRef: WebView? = null

    @OptIn(ExperimentalMaterial3Api::class)
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)

        val sessionStore = InstagramSessionStore(this)
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.removeAllCookies(null)
        cm.flush()

        val themeMode = UniDownApp.instance.prefs.themeMode.value
        val language = UniDownApp.instance.prefs.language.value

        setContent {
            UniDownTheme(themeMode = themeMode, languageCode = language) {
                Column(modifier = Modifier.fillMaxSize()) {
                    TopAppBar(
                        title = { Text("Instagram Login (Stories & Private)") },
                        navigationIcon = {
                            IconButton(onClick = { finish() }) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                            }
                        }
                    )
                    if (pageLoading) {
                        LinearProgressIndicator(color = BrandTeal)
                    }
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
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
                                    override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                        pageLoading = true
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        pageLoading = false
                                        val cookieStr = cm.getCookie("https://www.instagram.com") ?: return
                                        val parsed = parseCookieString(cookieStr)
                                        val sid = parsed["sessionid"]
                                        if (!sid.isNullOrBlank()) {
                                            sessionStore.save(
                                                sessionId = sid,
                                                csrfToken = parsed["csrftoken"],
                                                dsUserId = parsed["ds_user_id"]
                                            )
                                            cm.flush()
                                            scrubWebView(view)
                                            setResult(RESULT_OK)
                                            finish()
                                        }
                                    }
                                }
                                loadUrl("https://www.instagram.com/accounts/login/")
                            }
                        }
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        scrubWebView(webViewRef)
        webViewRef?.destroy()
        webViewRef = null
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

    private fun parseCookieString(raw: String): Map<String, String> =
        raw.split(';')
            .mapNotNull { part ->
                val eq = part.indexOf('=')
                if (eq > 0) {
                    part.substring(0, eq).trim() to part.substring(eq + 1).trim()
                } else null
            }
            .toMap()
}
