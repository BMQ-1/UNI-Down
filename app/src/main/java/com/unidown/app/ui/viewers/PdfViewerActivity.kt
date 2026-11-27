package com.unidown.app.ui.viewers

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.unidown.app.UniDownApp
import com.unidown.app.engine.security.SecurityPrivacyHelper
import com.unidown.app.ui.common.FormatUtils
import com.unidown.app.ui.theme.BrandTeal
import com.unidown.app.ui.theme.UniDownTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class PdfViewerActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val path = intent.getStringExtra("file_path") ?: intent.data?.path ?: run { finish(); return }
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
                PdfViewerScreen(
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
private fun PdfViewerScreen(file: File, onShare: () -> Unit, onBack: () -> Unit) {
    var pageCount by remember { mutableIntStateOf(0) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var error by remember { mutableStateOf<String?>(null) }
    val renderLock = remember { Any() }

    val pdfHandle = remember(file.absolutePath) {
        runCatching {
            val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = PdfRenderer(pfd)
            pfd to renderer
        }.onFailure { err ->
            error = err.message ?: "Failed to open PDF"
        }.getOrNull()
    }

    // Bounded 32 MB LRU bitmap cache so 100+ page PDFs never OOM
    val pageCache = remember(file.absolutePath) {
        object : LruCache<Int, Bitmap>(32 * 1024) {
            override fun sizeOf(key: Int, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
        }
    }

    LaunchedEffect(pdfHandle) {
        pageCount = pdfHandle?.second?.pageCount ?: 0
    }

    DisposableEffect(pdfHandle) {
        onDispose {
            pageCache.evictAll()
            synchronized(renderLock) {
                runCatching { pdfHandle?.second?.close() }
                runCatching { pdfHandle?.first?.close() }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("${file.name} (${pageCount}p)", maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    IconButton(onClick = { zoom = (zoom - 0.25f).coerceAtLeast(1f) }) {
                        Icon(Icons.Rounded.ZoomOut, contentDescription = "Zoom out")
                    }
                    IconButton(onClick = { zoom = (zoom + 0.25f).coerceAtMost(2.5f) }) {
                        Icon(Icons.Rounded.ZoomIn, contentDescription = "Zoom in")
                    }
                    IconButton(onClick = onShare) {
                        Icon(Icons.Rounded.Share, contentDescription = "Share")
                    }
                }
            )
        }
    ) { padding ->
        if (error != null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text(error!!, color = MaterialTheme.colorScheme.error)
            }
        } else if (pageCount == 0) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = BrandTeal)
            }
        } else {
            val hScroll = rememberScrollState()
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .background(Color(0xFF1F1F26))
            ) {
                val pageWidth = (maxWidth * zoom - 24.dp).coerceAtLeast(120.dp)
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .horizontalScroll(hScroll),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(count = pageCount, key = { it }) { index ->
                        var pageBmp by remember(index, pdfHandle) { mutableStateOf(pageCache.get(index)) }
                        LaunchedEffect(index, pdfHandle) {
                            if (pageBmp == null && pdfHandle != null) {
                                val rendered = withContext(Dispatchers.IO) {
                                    pageCache.get(index) ?: synchronized(renderLock) {
                                        runCatching {
                                            pdfHandle.second.openPage(index).use { page ->
                                                val scale = minOf(
                                                    2f,
                                                    1440f / page.width.coerceAtLeast(1),
                                                    2048f / page.height.coerceAtLeast(1)
                                                )
                                                val w = (page.width * scale).toInt().coerceAtLeast(1)
                                                val h = (page.height * scale).toInt().coerceAtLeast(1)
                                                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp ->
                                                    bmp.eraseColor(android.graphics.Color.WHITE)
                                                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                                    pageCache.put(index, bmp)
                                                }
                                            }
                                        }.getOrNull()
                                    }
                                }
                                pageBmp = rendered
                            }
                        }

                        Surface(shape = RoundedCornerShape(8.dp), shadowElevation = 4.dp) {
                            Column {
                                val bmp = pageBmp
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "Page ${index + 1}",
                                        contentScale = ContentScale.FillWidth,
                                        modifier = Modifier
                                            .width(pageWidth)
                                            .aspectRatio(bmp.width.toFloat() / bmp.height.toFloat())
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .width(pageWidth)
                                            .height(320.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        CircularProgressIndicator(color = BrandTeal)
                                    }
                                }
                                Text(
                                    "Page ${index + 1} / $pageCount",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(6.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
