package com.unidown.app.ui.viewers

import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil.ImageLoader
import coil.compose.rememberAsyncImagePainter
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import com.unidown.app.UniDownApp
import com.unidown.app.engine.security.SecurityPrivacyHelper
import com.unidown.app.ui.common.FormatUtils
import com.unidown.app.ui.theme.UniDownTheme
import java.io.File

class GifViewerActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val path = intent.getStringExtra("file_path") ?: run { finish(); return }
        val file = File(path)
        if (!SecurityPrivacyHelper.isSafeUserFile(this, file)) {
            finish()
            return
        }
        SecurityPrivacyHelper.applySecureFlag(this, UniDownApp.instance.prefs.screenPrivacyEnabled.value)

        setContent {
            val themeMode by UniDownApp.instance.prefs.themeMode.collectAsState()
            val language by UniDownApp.instance.prefs.language.collectAsState()
            UniDownTheme(themeMode = themeMode, languageCode = language) {
                GifViewerScreen(
                    file = file,
                    onShare = { FormatUtils.shareFile(this, file) },
                    onBack = { finish() }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GifViewerScreen(file: File, onShare: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val gifLoader = remember {
        ImageLoader.Builder(context)
            .components {
                if (Build.VERSION.SDK_INT >= 28) add(ImageDecoderDecoder.Factory())
                else add(GifDecoder.Factory())
            }
            .build()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(file.name, maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    IconButton(onClick = onShare) { Icon(Icons.Rounded.Share, contentDescription = "Share") }
                }
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(padding).background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            Image(
                painter = rememberAsyncImagePainter(model = file, imageLoader = gifLoader),
                contentDescription = file.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
