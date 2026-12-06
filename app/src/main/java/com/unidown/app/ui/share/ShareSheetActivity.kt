package com.unidown.app.ui.share

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.unidown.app.R
import com.unidown.app.UniDownApp
import com.unidown.app.data.model.DownloadInfoModel
import com.unidown.app.engine.downloader.DownloadService
import com.unidown.app.engine.extractor.MediaExtractorEngine
import com.unidown.app.engine.extractor.SiteCookieRequiredException
import com.unidown.app.engine.extractor.YtDlpManager
import com.unidown.app.engine.instagram.InstagramLoginRequiredException
import com.unidown.app.engine.security.SecurityPrivacyHelper
import com.unidown.app.engine.security.VaultAuthHelper
import com.unidown.app.ui.common.FormatUtils
import com.unidown.app.ui.instagram.InstagramLoginActivity
import com.unidown.app.ui.security.SiteCookieLoginActivity
import com.unidown.app.ui.theme.BrandTeal
import com.unidown.app.ui.theme.ErrorRed
import com.unidown.app.ui.theme.UniDownTheme
import com.unidown.app.ui.theme.WarningOrange
import kotlinx.coroutines.launch

/**
 * Floating translucent Share-Sheet overlay that lets users pick format,
 * 1-tap tagged MP3, optional clip range, and Direct-to-Vault without leaving the source app.
 */
class ShareSheetActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val raw = intent?.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim()
            ?: intent?.dataString?.trim()
            ?: ""
        val rawUrl = Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE).find(raw)?.value ?: raw
        val extractedUrl = com.unidown.app.engine.extractor.UrlSanitizer.cleanUrl(rawUrl)
        if (extractedUrl.isBlank()) {
            finish()
            return
        }

        val prefs = UniDownApp.instance.prefs
        SecurityPrivacyHelper.applySecureFlag(this, prefs.screenPrivacyEnabled.value)
        setContent {
            val themeMode by prefs.themeMode.collectAsState()
            val language by prefs.language.collectAsState()
            val appLockEnabled by prefs.appLockEnabled.collectAsState()
            var unlocked by remember { mutableStateOf(!prefs.appLockEnabled.value) }
            var showPinDialog by remember { mutableStateOf(false) }
            var pinInput by remember { mutableStateOf("") }
            var pinError by remember { mutableStateOf<String?>(null) }

            val triggerAuth = {
                VaultAuthHelper.authenticate(
                    context = this@ShareSheetActivity,
                    prefs = prefs,
                    title = "Unlock UNI-Down",
                    subtitle = "Authenticate to download shared link",
                    onAuthenticated = { unlocked = true },
                    onRequestPinFallback = {
                        pinInput = ""
                        pinError = null
                        showPinDialog = true
                    },
                    onError = { finish() }
                )
            }

            LaunchedEffect(appLockEnabled, unlocked) {
                if (appLockEnabled && !unlocked) {
                    triggerAuth()
                }
            }

            UniDownTheme(themeMode = themeMode, languageCode = language) {
                if (unlocked) {
                    ShareOverlaySheet(
                        targetUrl = extractedUrl,
                        onClose = { finish() }
                    )
                } else if (!showPinDialog) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            tonalElevation = 6.dp,
                            modifier = Modifier.padding(24.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(Icons.Rounded.Lock, contentDescription = null, tint = BrandTeal, modifier = Modifier.size(40.dp))
                                Spacer(Modifier.height(10.dp))
                                Text("UNI-Down is Locked", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(14.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    TextButton(onClick = { finish() }) { Text("Cancel") }
                                    Button(
                                        onClick = triggerAuth,
                                        colors = ButtonDefaults.buttonColors(containerColor = BrandTeal)
                                    ) { Text("Unlock") }
                                }
                            }
                        }
                    }
                } else if (showPinDialog) {
                    AlertDialog(
                        onDismissRequest = { finish() },
                        title = { Text("Enter Vault PIN") },
                        text = {
                            Column {
                                OutlinedTextField(
                                    value = pinInput,
                                    onValueChange = { pinInput = it; pinError = null },
                                    label = { Text("PIN") },
                                    singleLine = true,
                                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation()
                                )
                                if (pinError != null) {
                                    Spacer(Modifier.height(6.dp))
                                    Text(pinError!!, color = ErrorRed, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    if (prefs.verifyVaultPin(pinInput)) {
                                        showPinDialog = false
                                        unlocked = true
                                    } else {
                                        pinError = "Incorrect PIN"
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = BrandTeal)
                            ) { Text("Unlock") }
                        },
                        dismissButton = {
                            TextButton(onClick = { finish() }) { Text("Cancel") }
                        }
                    )
                }
            }
        }
    }

    companion object {
        fun parseTimestampToSec(raw: String): Double? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val parts = trimmed.split(":")
            return try {
                when (parts.size) {
                    1 -> parts[0].toDouble()
                    2 -> parts[0].toInt() * 60.0 + parts[1].toDouble()
                    3 -> parts[0].toInt() * 3600.0 + parts[1].toInt() * 60.0 + parts[2].toDouble()
                    else -> null
                }?.takeIf { it >= 0.0 }
            } catch (_: Exception) {
                null
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShareOverlaySheet(
    targetUrl: String,
    onClose: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = UniDownApp.instance.prefs
    val extractor = remember { MediaExtractorEngine(context.applicationContext) }

    var isLoading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var needsIgLogin by remember { mutableStateOf(false) }
    var needsCookieUrl by remember { mutableStateOf<String?>(null) }
    var retryTick by remember { mutableIntStateOf(0) }
    var info by remember { mutableStateOf<DownloadInfoModel?>(null) }
    var saveToVault by remember { mutableStateOf(false) }
    var showClipInputs by remember { mutableStateOf(false) }
    var clipStartText by remember { mutableStateOf("") }
    var clipEndText by remember { mutableStateOf("") }

    val loginLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            retryTick++
        }
    }

    LaunchedEffect(targetUrl, retryTick) {
        isLoading = true
        errorMsg = null
        needsIgLogin = false
        needsCookieUrl = null
        val res = extractor.extract(targetUrl, prefs.customExtractorUrl.value)
        isLoading = false
        res.onSuccess { info = it }.onFailure { err ->
            needsIgLogin = err is InstagramLoginRequiredException
            needsCookieUrl = (err as? SiteCookieRequiredException)?.targetUrl
            errorMsg = err.message ?: context.getString(R.string.no_links_found)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onClose,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 6.dp)
        ) {
            if (isLoading) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp, color = BrandTeal)
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.extracting), style = MaterialTheme.typography.titleMedium)
                }
            } else if (errorMsg != null) {
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = ErrorRed)
                        Spacer(Modifier.width(10.dp))
                        Text(errorMsg.orEmpty(), color = ErrorRed, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (needsIgLogin) {
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = { loginLauncher.launch(Intent(context, InstagramLoginActivity::class.java)) },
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
                                loginLauncher.launch(i)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = BrandTeal),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Rounded.Cookie, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.sign_in_cookie_picker), color = Color.White)
                        }
                    } else {
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { retryTick++ },
                                colors = ButtonDefaults.buttonColors(containerColor = BrandTeal),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Retry", color = Color.White)
                            }
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        isLoading = true
                                        YtDlpManager.update(context.applicationContext)
                                        retryTick++
                                    }
                                },
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Rounded.SystemUpdateAlt, contentDescription = null, tint = BrandTeal, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Update yt-dlp", color = BrandTeal)
                            }
                        }
                    }
                }
            } else {
                info?.let { model ->
                    val audioExts = remember { setOf("mp3", "m4a", "opus", "ogg", "wav", "flac", "aac") }
                    val videoLinks = remember(model.links) {
                        model.links.filter { !it.isAudioOnly && it.extension.lowercase() !in audioExts }
                    }
                    val audioLinks = remember(model.links, videoLinks) {
                        model.links.filter { it !in videoLinks }
                    }
                    var selectedTab by remember(model.url) {
                        mutableIntStateOf(if (videoLinks.isNotEmpty()) 0 else 1)
                    }
                    val displayedLinks = remember(selectedTab, videoLinks, audioLinks, model.links) {
                        if (videoLinks.isNotEmpty() && audioLinks.isNotEmpty()) {
                            if (selectedTab == 0) videoLinks else audioLinks
                        } else {
                            model.links
                        }
                    }
                    val canDownloadAll = (model.site.equals("Instagram", ignoreCase = true) && model.links.size > 1) ||
                        (model.site.equals("TikTok", ignoreCase = true) && model.links.count { it.extension.equals("jpg", true) } > 1)

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (!model.thumbnail.isNullOrBlank()) {
                            Box(
                                modifier = Modifier
                                    .size(width = 96.dp, height = 60.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                            ) {
                                AsyncImage(
                                    model = model.thumbnail,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                                model.durationSec?.takeIf { it > 0L }?.let { dur ->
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
                                text = model.title,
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
                                        text = model.site,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = BrandTeal,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                                if (model.username.isNotBlank()) {
                                    Text(
                                        text = model.username,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        if (canDownloadAll) {
                            val batchLinks = if (model.site.equals("TikTok", ignoreCase = true)) {
                                model.links.filter { it.extension.equals("jpg", true) }
                            } else {
                                model.links
                            }
                            Spacer(Modifier.width(8.dp))
                            Button(
                                onClick = {
                                    scope.launch {
                                        batchLinks.forEachIndexed { idx, lk ->
                                            DownloadService.enqueue(
                                                context = context.applicationContext,
                                                info = model.copy(title = "${model.title}_${idx + 1}"),
                                                link = lk,
                                                saveToVault = saveToVault
                                            )
                                        }
                                        Toast.makeText(context.applicationContext, R.string.link_added, Toast.LENGTH_SHORT).show()
                                        onClose()
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = BrandTeal),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text("All (${batchLinks.size})", color = Color.White, fontSize = 12.sp)
                            }
                        }
                    }

                    if (videoLinks.isNotEmpty() && audioLinks.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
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

                    Spacer(Modifier.height(10.dp))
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
                        Spacer(Modifier.height(8.dp))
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

                    Spacer(Modifier.height(10.dp))
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.heightIn(max = 320.dp)
                    ) {
                        val preferredLink = DownloadService.selectPreferredLink(displayedLinks, prefs.preferredQuality.value)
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
                                        val sSec = if (showClipInputs) ShareSheetActivity.parseTimestampToSec(clipStartText) else null
                                        val eSec = if (showClipInputs) ShareSheetActivity.parseTimestampToSec(clipEndText) else null
                                        scope.launch {
                                            DownloadService.enqueue(
                                                context = context.applicationContext,
                                                info = model,
                                                link = link,
                                                saveToVault = saveToVault,
                                                clipStartSec = sSec,
                                                clipEndSec = eSec
                                            )
                                            Toast.makeText(context.applicationContext, R.string.link_added, Toast.LENGTH_SHORT).show()
                                            onClose()
                                        }
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(shape = RoundedCornerShape(8.dp), color = BrandTeal) {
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
                                                            isWatermark -> WarningOrange.copy(alpha = 0.14f)
                                                            else -> MaterialTheme.colorScheme.surfaceContainerHigh
                                                        }
                                                    ) {
                                                        Text(
                                                            text = tag,
                                                            fontSize = 10.sp,
                                                            fontWeight = if (isNoWatermark) FontWeight.SemiBold else FontWeight.Normal,
                                                            color = when {
                                                                isNoWatermark -> BrandTeal
                                                                isWatermark -> WarningOrange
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
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}
