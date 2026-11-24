package com.unidown.app.ui.viewers

import android.graphics.Typeface
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import com.unidown.app.UniDownApp
import com.unidown.app.engine.security.SecurityPrivacyHelper
import com.unidown.app.ui.common.FormatUtils
import com.unidown.app.ui.theme.BrandTeal
import com.unidown.app.ui.theme.UniDownTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.commonmark.node.*
import org.commonmark.parser.Parser
import java.io.File
import java.util.zip.ZipFile

class DocViewerActivity : AppCompatActivity() {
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
                DocViewerScreen(
                    file = file,
                    onEditText = { FormatUtils.openTextEditor(this, file) },
                    onShare = { FormatUtils.shareFile(this, file) },
                    onBack = { finish() }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DocViewerScreen(
    file: File,
    onEditText: () -> Unit,
    onShare: () -> Unit,
    onBack: () -> Unit
) {
    val ext = file.extension.lowercase()
    var contentLines by remember { mutableStateOf<List<String>>(emptyList()) }
    var csvRows by remember { mutableStateOf<List<List<String>>>(emptyList()) }
    var fontTypeface by remember { mutableStateOf<Typeface?>(null) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(file.absolutePath) {
        withContext(Dispatchers.IO) {
            when (ext) {
                "ttf", "otf", "woff" -> {
                    fontTypeface = runCatching { Typeface.createFromFile(file) }.getOrNull()
                }
                "csv" -> {
                    csvRows = file.readLines().map { line -> line.split(",").map { it.trim().trim('"') } }
                }
                "json" -> {
                    val raw = file.readText()
                    val pretty = runCatching {
                        GsonBuilder().setPrettyPrinting().create().toJson(JsonParser.parseString(raw))
                    }.getOrDefault(raw)
                    contentLines = pretty.lines()
                }
                "md" -> {
                    val doc = Parser.builder().build().parse(file.readText())
                    contentLines = extractReadableMarkdown(doc)
                }
                "docx", "xlsx", "pptx" -> {
                    contentLines = extractOoxmlText(file, ext)
                }
                else -> {
                    contentLines = file.readLines()
                }
            }
            loading = false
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
                    if (ext in setOf("txt", "md", "json", "csv", "xml", "srt", "vtt")) {
                        IconButton(onClick = onEditText) { Icon(Icons.Rounded.Edit, contentDescription = "Edit") }
                    }
                    IconButton(onClick = onShare) { Icon(Icons.Rounded.Share, contentDescription = "Share") }
                }
            )
        }
    ) { padding ->
        if (loading) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = BrandTeal)
            }
        } else if (fontTypeface != null) {
            val ff = FontFamily(fontTypeface!!)
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text("Font Specimen: ${file.nameWithoutExtension}", color = BrandTeal, fontWeight = FontWeight.Bold)
                Text("أبجد هوز حطي كلمن سعفص قرشت ثخذ ضظغ", fontFamily = ff, fontSize = 28.sp)
                Text("The quick brown fox jumps over the lazy dog 0123456789", fontFamily = ff, fontSize = 22.sp)
                Text("Aa Bb Cc Dd Ee Ff Gg Hh Ii Jj Kk Ll Mm Nn Oo Pp Qq Rr Ss Tt Uu Vv Ww Xx Yy Zz", fontFamily = ff, fontSize = 18.sp)
            }
        } else if (ext == "csv") {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .horizontalScroll(rememberScrollState()),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(csvRows) { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { cell ->
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.widthIn(min = 90.dp, max = 220.dp)
                            ) {
                                Text(cell, modifier = Modifier.padding(8.dp), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .background(MaterialTheme.colorScheme.background),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(contentLines) { line ->
                    Text(
                        text = line,
                        style = if (ext == "json" || ext == "xml") {
                            MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
                        } else {
                            MaterialTheme.typography.bodyLarge
                        }
                    )
                }
            }
        }
    }
}

private fun extractReadableMarkdown(node: Node): List<String> {
    val lines = mutableListOf<String>()
    var child = node.firstChild
    while (child != null) {
        val sb = StringBuilder()
        collectText(child, sb)
        val txt = sb.toString().trim()
        if (txt.isNotEmpty()) lines.add(txt)
        child = child.next
    }
    return lines
}

private fun collectText(node: Node, out: StringBuilder) {
    if (node is Text) out.append(node.literal)
    else if (node is Code) out.append(node.literal)
    var c = node.firstChild
    while (c != null) {
        collectText(c, out)
        c = c.next
    }
}

private fun extractOoxmlText(file: File, ext: String): List<String> {
    return try {
        val lines = mutableListOf<String>()
        ZipFile(file).use { zip ->
            val targetPrefix = when (ext) {
                "docx" -> "word/document.xml"
                "pptx" -> "ppt/slides/slide"
                "xlsx" -> "xl/sharedStrings.xml"
                else -> ""
            }
            zip.entries().asSequence()
                .filter { it.name.startsWith(targetPrefix) && it.name.endsWith(".xml") }
                .sortedBy { it.name }
                .forEach { entry ->
                    val xml = zip.getInputStream(entry).bufferedReader().readText()
                    val textMatches = Regex("<(?:w:t|a:t|t)[^>]*>(.*?)</(?:w:t|a:t|t)>").findAll(xml)
                    val joined = textMatches.map { it.groupValues[1] }.joinToString(" ").trim()
                    if (joined.isNotEmpty()) {
                        if (ext == "pptx") lines.add("— ${entry.name.substringAfterLast('/')} —")
                        lines.add(joined)
                    }
                }
        }
        if (lines.isEmpty()) listOf("(No readable text extracted from $ext)") else lines
    } catch (t: Throwable) {
        listOf("Unable to parse $ext: ${t.message}")
    }
}
