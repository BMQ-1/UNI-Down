package com.unidown.app.ui.editors

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import android.media.ExifInterface
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.unidown.app.UniDownApp
import com.unidown.app.engine.files.PublicMediaExporter
import com.unidown.app.engine.security.SecurityPrivacyHelper
import com.unidown.app.ui.common.FormatUtils
import com.unidown.app.ui.theme.BrandTeal
import com.unidown.app.ui.theme.UniDownTheme
import com.unidown.app.R
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream

class ImageEditorActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        SecurityPrivacyHelper.applySecureFlag(this, UniDownApp.instance.prefs.screenPrivacyEnabled.value)
        val path = intent.getStringExtra("file_path") ?: run { finish(); return }
        val file = File(path)
        if (!file.exists()) {
            Toast.makeText(this, "File not found", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        setContent {
            val themeMode by UniDownApp.instance.prefs.themeMode.collectAsState()
            val language by UniDownApp.instance.prefs.language.collectAsState()
            UniDownTheme(themeMode = themeMode, languageCode = language) {
                ImageEditorScreen(
                    file = file,
                    onShare = { FormatUtils.shareFile(this, file) },
                    onBack = { finish() }
                )
            }
        }
    }
}

private enum class ImageFilter(val label: String) {
    ORIGINAL("Original"),
    GRAYSCALE("Gray"),
    SEPIA("Sepia"),
    WARM("Warm"),
    COOL("Cool"),
    INVERT("Invert"),
    CONTRAST("Contrast"),
    VIVID("Vivid"),
    BRIGHT("Bright")
}

private data class DrawStroke(val points: List<Offset>, val color: Color)
private data class TextOverlay(val text: String, val fontAsset: String?, val color: Color)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImageEditorScreen(file: File, onShare: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val baseBitmap = remember(file.absolutePath) { decodeSampledWithExif(file, maxDim = 2048) }

    var selectedFilter by remember { mutableStateOf(ImageFilter.ORIGINAL) }
    var rotationDeg by remember { mutableFloatStateOf(0f) }
    var flipH by remember { mutableStateOf(false) }
    var drawMode by remember { mutableStateOf(false) }
    var brushColor by remember { mutableStateOf(Color(0xFF579594)) }
    val strokes = remember { mutableStateListOf<DrawStroke>() }
    var activePoints by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var textOverlay by remember { mutableStateOf<TextOverlay?>(null) }
    var showTextDialog by remember { mutableStateOf(false) }

    val bundledFonts = remember {
        runCatching { context.assets.list("fonts")?.toList().orEmpty() }.getOrDefault(emptyList())
    }

    val processedBitmap = remember(baseBitmap, selectedFilter, rotationDeg, flipH) {
        if (baseBitmap == null) null else applyTransformAndFilter(baseBitmap, selectedFilter, rotationDeg, flipH)
    }

    fun saveEditedImage() {
        val src = processedBitmap ?: return
        val outBmp = src.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(outBmp)

        if (canvasSize.width > 0 && canvasSize.height > 0 && outBmp.width > 0 && outBmp.height > 0) {
            val fitScale = minOf(
                canvasSize.width.toFloat() / outBmp.width.toFloat(),
                canvasSize.height.toFloat() / outBmp.height.toFloat()
            ).coerceAtLeast(0.0001f)
            val drawnW = outBmp.width * fitScale
            val drawnH = outBmp.height * fitScale
            val offsetX = (canvasSize.width - drawnW) / 2f
            val offsetY = (canvasSize.height - drawnH) / 2f
            strokes.forEach { st ->
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = st.color.toArgb()
                    strokeWidth = 8f / fitScale
                    style = Paint.Style.STROKE
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                }
                for (i in 0 until st.points.size - 1) {
                    canvas.drawLine(
                        (st.points[i].x - offsetX) / fitScale,
                        (st.points[i].y - offsetY) / fitScale,
                        (st.points[i + 1].x - offsetX) / fitScale,
                        (st.points[i + 1].y - offsetY) / fitScale,
                        p
                    )
                }
            }
        }

        textOverlay?.let { ov ->
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ov.color.toArgb()
                textSize = outBmp.width * 0.08f
                textAlign = Paint.Align.CENTER
                if (!ov.fontAsset.isNullOrBlank()) {
                    typeface = runCatching { Typeface.createFromAsset(context.assets, "fonts/${ov.fontAsset}") }.getOrNull()
                }
            }
            canvas.drawText(ov.text, outBmp.width / 2f, outBmp.height * 0.85f, paint)
        }

        val parentDir = file.parentFile ?: context.getExternalFilesDir(null)
        val outFile = File(parentDir, "${file.nameWithoutExtension}_edited_${System.currentTimeMillis()}.jpg")
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                FileOutputStream(outFile).use { outBmp.compress(Bitmap.CompressFormat.JPEG, 94, it) }
                val prefs = UniDownApp.instance.prefs
                if (prefs.autoSaveGallery.value && !prefs.hideFromGallery.value) {
                    PublicMediaExporter.exportToDevice(context, outFile, prefs.publicFolderName.value)
                }
            }.onSuccess {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    Toast.makeText(context, "Saved: ${outFile.name}", Toast.LENGTH_LONG).show()
                }
            }.onFailure { err ->
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    Toast.makeText(context, err.message ?: "Save failed", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(file.name, maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    IconButton(onClick = { saveEditedImage() }) {
                        Icon(Icons.Rounded.Save, contentDescription = stringResource(R.string.save), tint = BrandTeal)
                    }
                    IconButton(onClick = onShare) {
                        Icon(Icons.Rounded.Share, contentDescription = "Share")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(Color(0xFF12121A))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .onSizeChanged { canvasSize = it }
                    .pointerInput(drawMode, brushColor) {
                        if (drawMode) {
                            detectDragGestures(
                                onDragStart = { offset -> activePoints = listOf(offset) },
                                onDrag = { change, _ ->
                                    change.consume()
                                    activePoints = activePoints + change.position
                                },
                                onDragEnd = {
                                    if (activePoints.size > 1) {
                                        strokes.add(DrawStroke(activePoints, brushColor))
                                    }
                                    activePoints = emptyList()
                                }
                            )
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                if (processedBitmap != null) {
                    Image(
                        bitmap = processedBitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                // Live brush stroke preview
                Canvas(modifier = Modifier.fillMaxSize()) {
                    (strokes + if (activePoints.isNotEmpty()) listOf(DrawStroke(activePoints, brushColor)) else emptyList())
                        .forEach { st ->
                            if (st.points.size > 1) {
                                val path = Path().apply {
                                    moveTo(st.points.first().x, st.points.first().y)
                                    st.points.drop(1).forEach { lineTo(it.x, it.y) }
                                }
                                drawPath(path, st.color, style = Stroke(width = 8f, cap = StrokeCap.Round))
                            }
                        }
                }

                textOverlay?.let { ov ->
                    Text(
                        text = ov.text,
                        color = ov.color,
                        style = MaterialTheme.typography.headlineMedium,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp)
                    )
                }
            }

            // Action Toolbar
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                IconButton(onClick = { rotationDeg = (rotationDeg + 90f) % 360f }) {
                    Icon(Icons.AutoMirrored.Rounded.RotateRight, contentDescription = "Rotate", tint = Color.White)
                }
                IconButton(onClick = { flipH = !flipH }) {
                    Icon(Icons.Rounded.Flip, contentDescription = "Flip", tint = Color.White)
                }
                IconButton(onClick = { drawMode = !drawMode }) {
                    Icon(Icons.Rounded.Brush, contentDescription = "Draw", tint = if (drawMode) BrandTeal else Color.White)
                }
                IconButton(onClick = { if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex) }) {
                    Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = "Undo", tint = Color.White)
                }
                IconButton(onClick = { showTextDialog = true }) {
                    Icon(Icons.Rounded.TextFields, contentDescription = "Text", tint = Color.White)
                }
            }

            if (drawMode) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    listOf(Color.White, Color.Black, BrandTeal, Color.Red, Color.Yellow, Color.Cyan).forEach { c ->
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(c)
                                .clickable { brushColor = c }
                        )
                    }
                }
            }

            // Filter Strip
            LazyRow(
                modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(ImageFilter.entries) { filter ->
                    FilterChip(
                        selected = selectedFilter == filter,
                        onClick = { selectedFilter = filter },
                        label = { Text(filter.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = BrandTeal,
                            selectedLabelColor = Color.White
                        )
                    )
                }
            }
        }
    }

    if (showTextDialog) {
        var inputText by remember { mutableStateOf(textOverlay?.text.orEmpty()) }
        var chosenFont by remember { mutableStateOf(bundledFonts.firstOrNull()) }
        var chosenColor by remember { mutableStateOf(Color.White) }

        AlertDialog(
            onDismissRequest = { showTextDialog = false },
            title = { Text("Add Text (Arabic & Latin Fonts)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        placeholder = { Text("Enter text…") },
                        singleLine = true
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(bundledFonts) { f ->
                            FilterChip(
                                selected = chosenFont == f,
                                onClick = { chosenFont = f },
                                label = { Text(f.substringBefore('.').take(12)) }
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(Color.White, Color.Black, BrandTeal, Color(0xFFE1BD73), Color.Red).forEach { c ->
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(c)
                                    .clickable { chosenColor = c }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    textOverlay = if (inputText.isBlank()) null else TextOverlay(inputText, chosenFont, chosenColor)
                    showTextDialog = false
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = {
                TextButton(onClick = { showTextDialog = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

private fun applyTransformAndFilter(
    src: Bitmap,
    filter: ImageFilter,
    rotationDeg: Float,
    flipH: Boolean
): Bitmap {
    val matrix = Matrix().apply {
        if (rotationDeg != 0f) postRotate(rotationDeg)
        if (flipH) postScale(-1f, 1f)
    }
    val transformed = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    if (filter == ImageFilter.ORIGINAL) return transformed

    val out = Bitmap.createBitmap(transformed.width, transformed.height, Bitmap.Config.ARGB_8888)
    val cm = ColorMatrix()
    when (filter) {
        ImageFilter.GRAYSCALE -> cm.setSaturation(0f)
        ImageFilter.SEPIA -> {
            cm.setSaturation(0f)
            val sepia = ColorMatrix(
                floatArrayOf(
                    1f, 0f, 0f, 0f, 28f,
                    0f, 0.92f, 0f, 0f, 14f,
                    0f, 0f, 0.72f, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            cm.postConcat(sepia)
        }
        ImageFilter.WARM -> cm.setScale(1.12f, 1.02f, 0.88f, 1f)
        ImageFilter.COOL -> cm.setScale(0.88f, 1.02f, 1.15f, 1f)
        ImageFilter.INVERT -> cm.set(
            floatArrayOf(
                -1f, 0f, 0f, 0f, 255f,
                0f, -1f, 0f, 0f, 255f,
                0f, 0f, -1f, 0f, 255f,
                0f, 0f, 0f, 1f, 0f
            )
        )
        ImageFilter.CONTRAST -> {
            val c = 1.45f
            val t = (-0.5f * c + 0.5f) * 255f
            cm.set(
                floatArrayOf(
                    c, 0f, 0f, 0f, t,
                    0f, c, 0f, 0f, t,
                    0f, 0f, c, 0f, t,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        }
        ImageFilter.VIVID -> cm.setSaturation(1.65f)
        ImageFilter.BRIGHT -> cm.set(
            floatArrayOf(
                1f, 0f, 0f, 0f, 35f,
                0f, 1f, 0f, 0f, 35f,
                0f, 0f, 1f, 0f, 35f,
                0f, 0f, 0f, 1f, 0f
            )
        )
        ImageFilter.ORIGINAL -> Unit
    }

    val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(cm) }
    Canvas(out).drawBitmap(transformed, 0f, 0f, paint)
    return out
}

private fun decodeSampledWithExif(file: File, maxDim: Int): Bitmap? {
    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, opts)
    var sample = 1
    while (opts.outWidth / sample > maxDim || opts.outHeight / sample > maxDim) {
        sample *= 2
    }
    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
    val bmp = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return null
    val orientation = runCatching {
        ExifInterface(file.absolutePath).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL
        )
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val degrees = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
    }
    if (degrees == 0f) return bmp
    val m = Matrix().apply { postRotate(degrees) }
    return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
}
