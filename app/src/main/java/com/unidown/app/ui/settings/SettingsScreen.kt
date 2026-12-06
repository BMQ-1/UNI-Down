package com.unidown.app.ui.settings

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAddCheck
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.unidown.app.UniDownApp
import com.unidown.app.data.prefs.DownloadPathMode
import com.unidown.app.engine.extractor.YtDlpManager
import com.unidown.app.engine.files.FileManagerRepository
import com.unidown.app.engine.instagram.InstagramSessionStore
import com.unidown.app.engine.security.SecurityPrivacyHelper
import com.unidown.app.engine.security.SiteCookieStore
import com.unidown.app.engine.security.VaultAuthHelper
import com.unidown.app.ui.common.FormatUtils
import com.unidown.app.ui.instagram.InstagramLoginActivity
import com.unidown.app.ui.security.SiteCookieLoginActivity
import com.unidown.app.ui.security.VaultPinSetupDialog
import com.unidown.app.ui.security.VaultPinVerifyDialog
import com.unidown.app.ui.theme.BrandTeal
import com.unidown.app.ui.theme.ErrorRed
import com.unidown.app.ui.theme.PlusGoldGradient
import com.yausername.youtubedl_android.YoutubeDL
import com.unidown.app.R
import kotlinx.coroutines.launch

private enum class SettingsSection(val label: String) {
    DOWNLOADS("Downloads & Quality"),
    NETWORK_ENGINE("Network & Engine"),
    PRIVACY_VAULT("Privacy & Vault"),
    APPEARANCE("Appearance & Player"),
    ACCOUNTS_STORAGE("Accounts & Storage")
}

@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = UniDownApp.instance.prefs
    val igSessionStore = remember { InstagramSessionStore(context) }
    val igSession by igSessionStore.session.collectAsState()
    val siteCookieStore = remember { SiteCookieStore(context) }
    val savedCookieDomains by siteCookieStore.domains.collectAsState()
    val igLoginLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { _ ->
        igSessionStore.current()
    }
    val cookiePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { _ -> }

    val themeMode by prefs.themeMode.collectAsState()
    val language by prefs.language.collectAsState()
    val pathMode by prefs.downloadPathMode.collectAsState()
    val autoSaveGallery by prefs.autoSaveGallery.collectAsState()
    val autoDeleteCompleted by prefs.autoDeleteCompleted.collectAsState()
    val parallelConnections by prefs.parallelConnections.collectAsState()
    val maxConcurrentDownloads by prefs.maxConcurrentDownloads.collectAsState()
    val preferredQuality by prefs.preferredQuality.collectAsState()
    val autoDownloadSubtitles by prefs.autoDownloadSubtitles.collectAsState()
    val preferredSubtitleLang by prefs.preferredSubtitleLang.collectAsState()
    val embedMetadata by prefs.embedMetadata.collectAsState()
    val clipboardPromptEnabled by prefs.clipboardPromptEnabled.collectAsState()
    val searchHistoryEnabled by prefs.searchHistoryEnabled.collectAsState()
    val sponsorBlockEnabled by prefs.sponsorBlockEnabled.collectAsState()
    val preferredVideoCodec by prefs.preferredVideoCodec.collectAsState()
    val customSafTreeUri by prefs.customSafTreeUri.collectAsState()
    val speedLimitKbps by prefs.speedLimitKbps.collectAsState()
    val filenameTemplate by prefs.filenameTemplate.collectAsState()
    val autoUpdateYtDlp by prefs.autoUpdateYtDlp.collectAsState()
    val scheduleWindowEnabled by prefs.scheduleWindowEnabled.collectAsState()
    val scheduleStartHour by prefs.scheduleStartHour.collectAsState()
    val scheduleEndHour by prefs.scheduleEndHour.collectAsState()
    val splitChaptersEnabled by prefs.splitChaptersEnabled.collectAsState()

    val safTreePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            prefs.setCustomSafTreeUri(uri.toString())
            Toast.makeText(context, "Custom download folder linked", Toast.LENGTH_SHORT).show()
        }
    }
    val publicFolderName by prefs.publicFolderName.collectAsState()
    val wifiOnlyDownloads by prefs.wifiOnlyDownloads.collectAsState()
    val hideExtensions by prefs.hideExtensions.collectAsState()
    val skipSeconds by prefs.skipSeconds.collectAsState()
    val pipEnabled by prefs.pipEnabled.collectAsState()
    val gesturesEnabled by prefs.gesturesEnabled.collectAsState()
    val customApiUrl by prefs.customExtractorUrl.collectAsState()
    val customSpleeterUrl by prefs.customSpleeterUrl.collectAsState()
    val activeIconAlias by prefs.activeIconAlias.collectAsState()
    val screenPrivacyEnabled by prefs.screenPrivacyEnabled.collectAsState()
    val stripExifEnabled by prefs.stripExifEnabled.collectAsState()
    val hideFromGallery by prefs.hideFromGallery.collectAsState()
    val vaultLockEnabled by prefs.vaultLockEnabled.collectAsState()
    val appLockEnabled by prefs.appLockEnabled.collectAsState()
    val vaultEncryptFiles by prefs.vaultEncryptFiles.collectAsState()

    val repo = remember { FileManagerRepository(context) }
    var storageStats by remember { mutableStateOf<FileManagerRepository.StorageStats?>(null) }
    var apiInput by remember(customApiUrl) { mutableStateOf(customApiUrl) }
    var showApiDialog by remember { mutableStateOf(false) }
    var spleeterInput by remember(customSpleeterUrl) { mutableStateOf(customSpleeterUrl) }
    var showSpleeterDialog by remember { mutableStateOf(false) }
    var folderInput by remember(publicFolderName) { mutableStateOf(publicFolderName) }
    var showFolderDialog by remember { mutableStateOf(false) }
    var showVaultPinSetup by remember { mutableStateOf(false) }
    var pendingVaultPinVerifyAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var ytdlpVersion by remember { mutableStateOf<String?>(null) }
    var isUpdatingYtdlp by remember { mutableStateOf(false) }
    var activeSection by remember { mutableStateOf<SettingsSection?>(null) }

    BackHandler(enabled = activeSection != null) {
        activeSection = null
    }

    LaunchedEffect(Unit) {
        storageStats = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { repo.computeStorageStats() }
        YtDlpManager.ensureInitialized(context)
        ytdlpVersion = YtDlpManager.getVersion(context)
    }

    val iconAliases = remember {
        listOf(
            "UniDownIcon1" to R.drawable.ic_unidown_badge,
            "UniDownIcon2" to R.mipmap.ic_icon2_new,
            "UniDownIcon3" to R.mipmap.ic_icon3,
            "UniDownIcon4" to R.mipmap.ic_icon4,
            "UniDownIcon5" to R.mipmap.ic_icon5,
            "UniDownIcon6" to R.mipmap.ic_icon6,
            "UniDownIcon7" to R.mipmap.ic_icon7,
            "UniDownIcon8" to R.mipmap.ic_icon8
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            if (activeSection == null) {
                Text(
                    text = stringResource(R.string.settings_title),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    IconButton(onClick = { activeSection = null }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = activeSection!!.label,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        if (activeSection == null) {
            storageStats?.let { stats ->
                item {
                    val totalUsed = stats.myFilesBytes + stats.vaultBytes + stats.trashBytes + stats.tempCacheBytes
                    SettingsCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("App Storage", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "${FormatUtils.formatBytes(totalUsed)} used",
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                color = BrandTeal,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Files ${FormatUtils.formatBytes(stats.myFilesBytes)} · Vault ${FormatUtils.formatBytes(stats.vaultBytes)} · Cache ${FormatUtils.formatBytes(stats.tempCacheBytes)}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item {
                val themeLabel = when (themeMode) {
                    1 -> "Dark"
                    2 -> "Light"
                    else -> "System"
                }
                val downloadsSummary = "$preferredQuality · $preferredVideoCodec · $parallelConnections chunks${if (wifiOnlyDownloads) " · Wi-Fi only" else ""}"
                val engineSummary = "yt-dlp ${ytdlpVersion ?: "ready"}${if (customApiUrl.isNotBlank()) " · Custom API" else ""}"
                val privacySummary = "${if (vaultLockEnabled) "Vault locked" else "Vault open"} · ${if (stripExifEnabled) "EXIF strip on" else "EXIF strip off"}"
                val appearanceSummary = "$themeLabel · ${language.uppercase()} · PiP ${if (pipEnabled) "on" else "off"}"
                val accountsSummary = "IG ${if (igSession != null) "connected" else "signed out"} · ${savedCookieDomains.size} site cookies"

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingsHubRow(
                        icon = Icons.Rounded.Download,
                        title = SettingsSection.DOWNLOADS.label,
                        summary = downloadsSummary,
                        onClick = { activeSection = SettingsSection.DOWNLOADS }
                    )
                    SettingsHubRow(
                        icon = Icons.Rounded.Tune,
                        title = SettingsSection.NETWORK_ENGINE.label,
                        summary = engineSummary,
                        onClick = { activeSection = SettingsSection.NETWORK_ENGINE }
                    )
                    SettingsHubRow(
                        icon = Icons.Rounded.Shield,
                        title = SettingsSection.PRIVACY_VAULT.label,
                        summary = privacySummary,
                        onClick = { activeSection = SettingsSection.PRIVACY_VAULT }
                    )
                    SettingsHubRow(
                        icon = Icons.Rounded.Palette,
                        title = SettingsSection.APPEARANCE.label,
                        summary = appearanceSummary,
                        onClick = { activeSection = SettingsSection.APPEARANCE }
                    )
                    SettingsHubRow(
                        icon = Icons.Rounded.ManageAccounts,
                        title = SettingsSection.ACCOUNTS_STORAGE.label,
                        summary = accountsSummary,
                        onClick = { activeSection = SettingsSection.ACCOUNTS_STORAGE }
                    )
                }
            }

            item {
                SectionHeader(stringResource(R.string.sec_about))
                SettingsCard {
                    Text(
                        "UNI-Down v${com.unidown.app.BuildConfig.VERSION_NAME} (${com.unidown.app.BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.about_foss_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
        }

        if (activeSection == SettingsSection.APPEARANCE) {
        // Appearance & Language
        item { SectionHeader(stringResource(R.string.sec_appearance)) }
        item {
            SettingsCard {
                Text(stringResource(R.string.theme_mode), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        1 to R.string.theme_dark,
                        2 to R.string.theme_light,
                        3 to R.string.theme_system
                    ).forEach { (mode, resId) ->
                        FilterChip(
                            selected = themeMode == mode,
                            onClick = { prefs.setThemeMode(mode) },
                            label = { Text(stringResource(resId)) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = BrandTeal, selectedLabelColor = Color.White)
                        )
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))

                Text(stringResource(R.string.language), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("ar" to R.string.lang_ar, "en" to R.string.lang_en).forEach { (code, resId) ->
                        FilterChip(
                            selected = language == code,
                            onClick = { prefs.setLanguage(code) },
                            label = { Text(stringResource(resId)) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = BrandTeal, selectedLabelColor = Color.White)
                        )
                    }
                }
            }
        }

        // Dynamic App Icon Switcher
        item { SectionHeader(stringResource(R.string.sec_app_icon)) }
        item {
            SettingsCard {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(iconAliases) { (alias, mipmapRes) ->
                        val selected = activeIconAlias == alias
                        Image(
                            painter = painterResource(mipmapRes),
                            contentDescription = alias,
                            modifier = Modifier
                                .size(54.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .then(
                                    if (selected) Modifier.border(3.dp, BrandTeal, RoundedCornerShape(14.dp))
                                    else Modifier.border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
                                )
                                .clickable {
                                    LauncherIconHelper.applyLauncherIcon(context, alias)
                                    prefs.setActiveIconAlias(alias)
                                    Toast.makeText(context, "Launcher icon updated", Toast.LENGTH_SHORT).show()
                                }
                        )
                    }
                }
            }
        }

        // Download Settings
        }
        if (activeSection == SettingsSection.DOWNLOADS) {
        item { SectionHeader(stringResource(R.string.sec_downloads)) }
        item {
            SettingsCard {
                Text(stringResource(R.string.download_path_mode), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                val modes = listOf(
                    DownloadPathMode.BY_MY_FILES to R.string.path_my_files,
                    DownloadPathMode.BY_SOURCE to R.string.path_by_source,
                    DownloadPathMode.BY_TYPE to R.string.path_by_type,
                    DownloadPathMode.BY_ASKING_ME to R.string.path_ask_me
                )
                modes.forEach { (m, labelRes) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { prefs.setDownloadPathMode(m) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = pathMode == m, onClick = { prefs.setDownloadPathMode(m) })
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(labelRes))
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                SwitchRow(Icons.Rounded.PhotoLibrary, stringResource(R.string.auto_save_gallery), autoSaveGallery) {
                    prefs.setAutoSaveGallery(it)
                    SecurityPrivacyHelper.syncNoMediaFile(context, hideFromGallery)
                }
                if (hideFromGallery) {
                    Text(
                        "Auto-Save & SAF export are paused while Hide from Gallery is active.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 36.dp, bottom = 6.dp)
                    )
                } else if (customSafTreeUri.isNotBlank()) {
                    Text(
                        "Custom SAF Folder is linked and takes priority over Auto-Save to Gallery.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 36.dp, bottom = 6.dp)
                    )
                }
                if (autoSaveGallery) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showFolderDialog = true }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Folder, null, tint = BrandTeal)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Public Album / Files Folder", style = MaterialTheme.typography.bodyLarge)
                            Text("Movies / Pictures / Downloads / $publicFolderName", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                SwitchRow(Icons.Rounded.Wifi, "Wi-Fi Only Downloads", wifiOnlyDownloads) {
                    prefs.setWifiOnlyDownloads(it)
                }
                SwitchRow(Icons.Rounded.AutoDelete, stringResource(R.string.auto_delete_completed), autoDeleteCompleted) {
                    prefs.setAutoDeleteCompleted(it)
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                Text("Download Speed Threads (${parallelConnections}x parallel)", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(2, 4, 6, 8).forEach { count ->
                        FilterChip(
                            selected = parallelConnections == count,
                            onClick = { prefs.setParallelConnections(count) },
                            label = { Text("${count}x") },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = BrandTeal, selectedLabelColor = Color.White)
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("Max Concurrent Downloads ($maxConcurrentDownloads active)", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1, 2, 3, 4).forEach { cap ->
                        FilterChip(
                            selected = maxConcurrentDownloads == cap,
                            onClick = { prefs.setMaxConcurrentDownloads(cap) },
                            label = { Text("$cap") },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = BrandTeal, selectedLabelColor = Color.White)
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                SwitchRow(Icons.Rounded.Subtitles, "Auto-Download Subtitles", autoDownloadSubtitles) {
                    prefs.setAutoDownloadSubtitles(it)
                }
                if (autoDownloadSubtitles) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("en", "ar", "es", "fr", "de").forEach { lang ->
                            FilterChip(
                                selected = preferredSubtitleLang == lang,
                                onClick = { prefs.setPreferredSubtitleLang(lang) },
                                label = { Text(lang.uppercase()) },
                                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = BrandTeal, selectedLabelColor = Color.White)
                            )
                        }
                    }
                    SwitchRow(Icons.Rounded.ClosedCaption, "Embed Soft Subtitles Into Video", embedMetadata) {
                        prefs.setEmbedMetadata(it)
                    }
                }
                Spacer(Modifier.height(6.dp))
                SwitchRow(Icons.Rounded.ContentPasteGo, "Clipboard URL Prompt Banner", clipboardPromptEnabled) {
                    prefs.setClipboardPromptEnabled(it)
                }
                SwitchRow(Icons.Rounded.History, "Save Recent Search Links", searchHistoryEnabled) {
                    prefs.setSearchHistoryEnabled(it)
                }
                SwitchRow(Icons.Rounded.FastForward, stringResource(R.string.sponsorblock_toggle), sponsorBlockEnabled) {
                    prefs.setSponsorBlockEnabled(it)
                }
                SwitchRow(
                    Icons.Rounded.Schedule,
                    "Download Schedule (${"%02d".format(scheduleStartHour)}:00–${"%02d".format(scheduleEndHour)}:00)",
                    scheduleWindowEnabled
                ) {
                    prefs.setScheduleWindowEnabled(it)
                }
                if (scheduleWindowEnabled) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 36.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedButton(
                            onClick = { prefs.setScheduleHours((scheduleStartHour + 1) % 24, scheduleEndHour) },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Start: ${"%02d".format(scheduleStartHour)}:00")
                        }
                        OutlinedButton(
                            onClick = { prefs.setScheduleHours(scheduleStartHour, (scheduleEndHour + 1) % 24) },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("End: ${"%02d".format(scheduleEndHour)}:00")
                        }
                    }
                }
                SwitchRow(Icons.AutoMirrored.Rounded.PlaylistAddCheck, stringResource(R.string.split_chapters_title), splitChaptersEnabled) {
                    prefs.setSplitChaptersEnabled(it)
                }
                Spacer(Modifier.height(10.dp))
                Text(stringResource(R.string.preferred_codec_title), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("COMPAT" to "H.264 (Compatible)", "HIGH" to "VP9 / AV1 (4K/HDR)").forEach { (code, label) ->
                        FilterChip(
                            selected = preferredVideoCodec == code,
                            onClick = { prefs.setPreferredVideoCodec(code) },
                            label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = BrandTeal, selectedLabelColor = Color.White)
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("Preferred Quick-Download Quality", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val qOptions = listOf(
                        "BEST" to "Best",
                        "1080" to "1080p",
                        "720" to "720p",
                        "480" to "480p",
                        "AUDIO" to "Audio"
                    )
                    items(qOptions) { (key, label) ->
                        FilterChip(
                            selected = preferredQuality == key,
                            onClick = { prefs.setPreferredQuality(key) },
                            label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = BrandTeal, selectedLabelColor = Color.White)
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(stringResource(R.string.speed_limit_title), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val speedOpts = listOf(0 to "Unlimited", 1024 to "1 MB/s", 2048 to "2 MB/s", 5120 to "5 MB/s")
                    items(speedOpts) { (kbps, label) ->
                        FilterChip(
                            selected = speedLimitKbps == kbps,
                            onClick = { prefs.setSpeedLimitKbps(kbps) },
                            label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = BrandTeal, selectedLabelColor = Color.White)
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(stringResource(R.string.filename_template_title), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val templates = listOf(
                        "{title} ({quality})" to "Title (Quality)",
                        "{title} [{uploader}] ({quality})" to "Title [Uploader]",
                        "{title}" to "Title Only"
                    )
                    items(templates) { (tpl, label) ->
                        FilterChip(
                            selected = filenameTemplate == tpl,
                            onClick = { prefs.setFilenameTemplate(tpl) },
                            label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = BrandTeal, selectedLabelColor = Color.White)
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { safTreePicker.launch(null) },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = BrandTeal, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (customSafTreeUri.isBlank()) stringResource(R.string.pick_saf_folder)
                            else stringResource(R.string.saf_folder_linked),
                            maxLines = 1
                        )
                    }
                    if (customSafTreeUri.isNotBlank()) {
                        TextButton(onClick = { prefs.setCustomSafTreeUri("") }) {
                            Text("Reset", color = ErrorRed)
                        }
                    }
                }
                SwitchRow(Icons.Rounded.Update, stringResource(R.string.auto_update_ytdlp), autoUpdateYtDlp) {
                    prefs.setAutoUpdateYtDlp(it)
                    com.unidown.app.engine.extractor.YtDlpUpdateWorker.syncSchedule(context, it)
                }
            }
        }

        // Files & Storage
        }
        if (activeSection == SettingsSection.ACCOUNTS_STORAGE) {
        item { SectionHeader(stringResource(R.string.sec_files)) }
        item {
            SettingsCard {
                SwitchRow(Icons.Rounded.VisibilityOff, stringResource(R.string.hide_extensions), hideExtensions) {
                    prefs.setHideExtensions(it)
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                Text("Storage Analyzer", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                val stats = storageStats
                if (stats != null) {
                    Text(
                        "My Files: ${FormatUtils.formatBytes(stats.myFilesBytes)}  ·  Private Vault: ${FormatUtils.formatBytes(stats.vaultBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "Trash: ${FormatUtils.formatBytes(stats.trashBytes)}  ·  Temp & Cache: ${FormatUtils.formatBytes(stats.tempCacheBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    context.cacheDir?.deleteRecursively()
                                    context.externalCacheDir?.deleteRecursively()
                                    context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS)?.listFiles()
                                        ?.filter { it.isDirectory && (it.name.startsWith("tmp_") || it.name.startsWith("tmp_hls_")) }
                                        ?.forEach { it.deleteRecursively() }
                                    storageStats = repo.computeStorageStats()
                                }
                                Toast.makeText(context, "Temporary files cleaned", Toast.LENGTH_SHORT).show()
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) { Text("Clean Temp & Cache") }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    repo.emptyTrash()
                                    storageStats = repo.computeStorageStats()
                                }
                                Toast.makeText(context, "Trash emptied", Toast.LENGTH_SHORT).show()
                            }
                        },
                        shape = RoundedCornerShape(10.dp)
                    ) { Text(stringResource(R.string.empty_trash), color = ErrorRed) }
                }
            }
        }

        // Media Player Settings
        }
        if (activeSection == SettingsSection.APPEARANCE) {
        item { SectionHeader(stringResource(R.string.sec_player)) }
        item {
            SettingsCard {
                Text("${stringResource(R.string.skip_seconds)}: ${skipSeconds}s", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(5, 10, 15, 30).forEach { sec ->
                        FilterChip(
                            selected = skipSeconds == sec,
                            onClick = { prefs.setSkipSeconds(sec) },
                            label = { Text("${sec}s") },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = BrandTeal, selectedLabelColor = Color.White)
                        )
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                SwitchRow(Icons.Rounded.PictureInPictureAlt, stringResource(R.string.pip_mode), pipEnabled) {
                    prefs.setPipEnabled(it)
                }
                SwitchRow(Icons.Rounded.TouchApp, stringResource(R.string.gestures_enabled), gesturesEnabled) {
                    prefs.setGesturesEnabled(it)
                }
            }
        }

        // Extractor Engine Settings
        }
        if (activeSection == SettingsSection.NETWORK_ENGINE) {
        item { SectionHeader(stringResource(R.string.sec_extractor)) }
        item {
            SettingsCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !isUpdatingYtdlp) {
                            scope.launch {
                                isUpdatingYtdlp = true
                                val res = YtDlpManager.update(context, YoutubeDL.UpdateChannel.STABLE)
                                ytdlpVersion = YtDlpManager.getVersion(context)
                                isUpdatingYtdlp = false
                                res.onSuccess { status ->
                                    val ver = ytdlpVersion ?: "latest"
                                    val msg = when (status) {
                                        YoutubeDL.UpdateStatus.DONE -> context.getString(R.string.ytdlp_updated, ver)
                                        YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> context.getString(R.string.ytdlp_up_to_date, ver)
                                        else -> "yt-dlp: $ver"
                                    }
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }.onFailure { err ->
                                    Toast.makeText(context, err.message ?: "Update failed", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.SystemUpdate, contentDescription = null, tint = BrandTeal)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.update_ytdlp), style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (isUpdatingYtdlp) {
                                stringResource(R.string.ytdlp_updating)
                            } else {
                                stringResource(R.string.ytdlp_version_fmt, ytdlpVersion ?: "Bundled (Initializing…)")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                        )
                    }
                    if (isUpdatingYtdlp) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = BrandTeal)
                    } else {
                        Icon(Icons.Rounded.Refresh, contentDescription = null)
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showApiDialog = true }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Api, contentDescription = null, tint = BrandTeal)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.custom_api_url), style = MaterialTheme.typography.titleMedium)
                        Text(
                            customApiUrl.ifBlank { "Disabled (Using built-in yt-dlp + Direct + HLS engine)" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                        )
                    }
                    Icon(Icons.Rounded.Edit, contentDescription = null)
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showSpleeterDialog = true }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = BrandTeal)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Custom AI Stem Separation URL (Optional)", style = MaterialTheme.typography.titleMedium)
                        Text(
                            customSpleeterUrl.ifBlank { "Disabled (Using 100% private offline FFmpeg DSP)" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                        )
                    }
                    Icon(Icons.Rounded.Edit, contentDescription = null)
                }
            }
        }

        // Instagram Account (Stories & Private Media)
        }
        if (activeSection == SettingsSection.ACCOUNTS_STORAGE) {
        item { SectionHeader(stringResource(R.string.sec_instagram)) }
        item {
            SettingsCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.CameraAlt, contentDescription = null, tint = BrandTeal)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (igSession != null) {
                                stringResource(R.string.ig_logged_in, igSession?.dsUserId ?: "Active")
                            } else {
                                stringResource(R.string.ig_logged_out)
                            },
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.ig_login_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            igLoginLauncher.launch(Intent(context, InstagramLoginActivity::class.java))
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = BrandTeal),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.ig_login), color = Color.White)
                    }
                    if (igSession != null) {
                        OutlinedButton(
                            onClick = { igSessionStore.clear() },
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(stringResource(R.string.ig_logout))
                        }
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))
                Text(stringResource(R.string.cookie_picker_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    if (savedCookieDomains.isEmpty()) "Sign in to YouTube, X, TikTok, or any private site inside an ephemeral WebView."
                    else "Encrypted cookies saved for: ${savedCookieDomains.sorted().joinToString(", ")}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = {
                            cookiePickerLauncher.launch(Intent(context, SiteCookieLoginActivity::class.java))
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Cookie, contentDescription = null, tint = BrandTeal, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.open_cookie_picker))
                    }
                    if (savedCookieDomains.isNotEmpty()) {
                        OutlinedButton(
                            onClick = { siteCookieStore.clearAll() },
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(stringResource(R.string.clear))
                        }
                    }
                }
            }
        }

        // Privacy & Security Controls
        }
        if (activeSection == SettingsSection.PRIVACY_VAULT) {
        item { SectionHeader(stringResource(R.string.sec_privacy)) }
        item {
            SettingsCard {
                SwitchRow(Icons.Rounded.Lock, "App Biometric / Device Lock", appLockEnabled) { enable ->
                    if (enable) {
                        if (!VaultAuthHelper.canUseBiometricsOrDeviceCredential(context) && !prefs.hasVaultPin()) {
                            Toast.makeText(context, "Enroll a device lock/biometric or set a Vault PIN first", Toast.LENGTH_LONG).show()
                        } else {
                            VaultAuthHelper.authenticate(
                                context = context,
                                prefs = prefs,
                                title = "Enable App Lock",
                                subtitle = "Confirm identity to require authentication on app launch",
                                onAuthenticated = { prefs.setAppLockEnabled(true) },
                                onRequestPinFallback = { pendingVaultPinVerifyAction = { prefs.setAppLockEnabled(true) } },
                                onError = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
                            )
                        }
                    } else {
                        VaultAuthHelper.authenticate(
                            context = context,
                            prefs = prefs,
                            title = "Disable App Lock",
                            subtitle = "Confirm identity to turn off app launch lock",
                            onAuthenticated = { prefs.setAppLockEnabled(false) },
                            onRequestPinFallback = { pendingVaultPinVerifyAction = { prefs.setAppLockEnabled(false) } },
                            onError = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
                        )
                    }
                }
                SwitchRow(Icons.Rounded.Fingerprint, "Private Vault Biometric / PIN Lock", vaultLockEnabled) { enable ->
                    if (enable) {
                        if (!VaultAuthHelper.canUseBiometricsOrDeviceCredential(context) && !prefs.hasVaultPin()) {
                            showVaultPinSetup = true
                        } else {
                            prefs.setVaultLockEnabled(true)
                        }
                    } else {
                        VaultAuthHelper.authenticate(
                            context = context,
                            prefs = prefs,
                            title = "Disable Vault Lock",
                            subtitle = "Confirm identity before unlocking Private Vault",
                            onAuthenticated = { prefs.setVaultLockEnabled(false) },
                            onRequestPinFallback = { pendingVaultPinVerifyAction = { prefs.setVaultLockEnabled(false) } },
                            onError = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (vaultLockEnabled && prefs.hasVaultPin()) {
                                pendingVaultPinVerifyAction = { showVaultPinSetup = true }
                            } else {
                                showVaultPinSetup = true
                            }
                        }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Pin, null, tint = BrandTeal)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(if (prefs.hasVaultPin()) "Change Private Vault PIN" else "Set Private Vault PIN", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            if (prefs.hasVaultPin()) "Fallback PIN configured (SHA-256)" else "Optional PIN fallback alongside biometrics",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                SwitchRow(Icons.Rounded.EnhancedEncryption, "Encrypt Private Vault Files (AES-256)", vaultEncryptFiles) {
                    prefs.setVaultEncryptFiles(it)
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                SwitchRow(Icons.Rounded.Security, stringResource(R.string.screen_privacy), screenPrivacyEnabled) {
                    prefs.setScreenPrivacyEnabled(it)
                }
                SwitchRow(Icons.Rounded.HideImage, stringResource(R.string.strip_exif), stripExifEnabled) {
                    prefs.setStripExifEnabled(it)
                }
                SwitchRow(Icons.Rounded.VisibilityOff, stringResource(R.string.hide_from_gallery), hideFromGallery) {
                    prefs.setHideFromGallery(it)
                    SecurityPrivacyHelper.syncNoMediaFile(context, it)
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                OutlinedButton(
                    onClick = {
                        val exportAction = {
                            scope.launch {
                                val outZip = java.io.File(repo.rootDir, "VaultBackup_${System.currentTimeMillis()}.zip")
                                val res = repo.exportVaultBackupZip(outZip)
                                res.onSuccess { zipFile ->
                                    FormatUtils.shareFile(context, zipFile)
                                }.onFailure { err ->
                                    Toast.makeText(context, err.message ?: "Backup failed", Toast.LENGTH_SHORT).show()
                                }
                            }
                            Unit
                        }
                        if (vaultLockEnabled || prefs.hasVaultPin()) {
                            VaultAuthHelper.authenticate(
                                context = context,
                                prefs = prefs,
                                title = "Export Decrypted Vault Backup",
                                subtitle = "Verify identity before exporting decrypted vault files",
                                onAuthenticated = exportAction,
                                onRequestPinFallback = { pendingVaultPinVerifyAction = exportAction },
                                onError = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
                            )
                        } else {
                            exportAction()
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Archive, contentDescription = null, tint = BrandTeal)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.export_vault_backup))
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { prefs.setOnboardingDone(false) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = BrandTeal)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.view_app_rundown))
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        SecurityPrivacyHelper.wipeAllPrivacyData(context)
                        igSessionStore.current()
                        Toast.makeText(context, R.string.privacy_wiped, Toast.LENGTH_SHORT).show()
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.DeleteSweep, contentDescription = null, tint = ErrorRed)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.wipe_privacy_data), color = ErrorRed)
                }
            }
        }

        }
    }

    if (showVaultPinSetup) {
        VaultPinSetupDialog(
            prefs = prefs,
            onDismiss = { showVaultPinSetup = false },
            onSaved = {
                showVaultPinSetup = false
                Toast.makeText(context, "Private Vault PIN saved", Toast.LENGTH_SHORT).show()
            }
        )
    }

    pendingVaultPinVerifyAction?.let { action ->
        VaultPinVerifyDialog(
            prefs = prefs,
            onDismiss = { pendingVaultPinVerifyAction = null },
            onUnlocked = {
                pendingVaultPinVerifyAction = null
                action()
            }
        )
    }

    if (showFolderDialog) {
        AlertDialog(
            onDismissRequest = { showFolderDialog = false },
            title = { Text("Public Album / Files Folder") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Completed media is exported to Movies/<folder>, Pictures/<folder>, Music/<folder>, and Downloads/<folder> so it appears in Gallery and Files.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = folderInput,
                        onValueChange = { folderInput = it },
                        singleLine = true,
                        placeholder = { Text("UNI-Down") }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    prefs.setPublicFolderName(folderInput)
                    showFolderDialog = false
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = {
                TextButton(onClick = { showFolderDialog = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    if (showSpleeterDialog) {
        AlertDialog(
            onDismissRequest = { showSpleeterDialog = false },
            title = { Text("Custom Spleeter / AI Separation URL") },
            text = {
                OutlinedTextField(
                    value = spleeterInput,
                    onValueChange = { spleeterInput = it },
                    placeholder = { Text("https://your-spleeter.example/separate") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    prefs.setCustomSpleeterUrl(spleeterInput)
                    showSpleeterDialog = false
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = {
                TextButton(onClick = { showSpleeterDialog = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    if (showApiDialog) {
        AlertDialog(
            onDismissRequest = { showApiDialog = false },
            title = { Text(stringResource(R.string.custom_api_url)) },
            text = {
                OutlinedTextField(
                    value = apiInput,
                    onValueChange = { apiInput = it },
                    placeholder = { Text("https://your-extractor.example/star/index.php") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    prefs.setCustomExtractorUrl(apiInput)
                    showApiDialog = false
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = {
                TextButton(onClick = { showApiDialog = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

@Composable
private fun SettingsHubRow(
    icon: ImageVector,
    title: String,
    summary: String,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(BrandTeal.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = BrandTeal, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = summary,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
            }
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = BrandTeal,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 4.dp)
    )
}

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), content = content)
    }
}

@Composable
private fun SwitchRow(
    icon: ImageVector,
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = BrandTeal)
        Spacer(Modifier.width(12.dp))
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedTrackColor = BrandTeal)
        )
    }
}
