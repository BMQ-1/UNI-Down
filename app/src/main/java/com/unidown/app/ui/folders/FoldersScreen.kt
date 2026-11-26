package com.unidown.app.ui.folders

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.unidown.app.engine.security.SecurityPrivacyHelper
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import com.unidown.app.UniDownApp
import com.unidown.app.data.model.DuplicateGroup
import com.unidown.app.data.model.FileCategory
import com.unidown.app.data.model.FileItem
import com.unidown.app.data.model.MediaMetadataInfo
import com.unidown.app.data.prefs.SortBy
import com.unidown.app.engine.ffmpeg.FFmpegMuxer
import com.unidown.app.engine.files.FileManagerRepository
import com.unidown.app.engine.files.PublicMediaExporter
import com.unidown.app.engine.security.VaultAuthHelper
import com.unidown.app.engine.security.VaultCryptoHelper
import com.unidown.app.ui.common.FormatUtils
import com.unidown.app.ui.security.VaultPinVerifyDialog
import com.unidown.app.ui.theme.BrandTeal
import com.unidown.app.ui.theme.ErrorRed
import com.unidown.app.ui.theme.WarningOrange
import com.unidown.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FoldersScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = UniDownApp.instance.prefs
    val repo = remember { FileManagerRepository(context) }

    val sortBy by prefs.sortBy.collectAsState()
    val isGrid by prefs.isGridView.collectAsState()
    val hideExt by prefs.hideExtensions.collectAsState()
    val pinnedPaths by prefs.pinnedPaths.collectAsState()

    var category by remember { mutableStateOf(FileCategory.FOLDERS) }
    var currentDir by remember { mutableStateOf(repo.rootDir) }
    var searchQuery by remember { mutableStateOf("") }
    var files by remember { mutableStateOf<List<FileItem>>(emptyList()) }
    var refreshTick by remember { mutableIntStateOf(0) }

    var showSortMenu by remember { mutableStateOf(false) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var showRecorderDialog by remember { mutableStateOf(false) }
    var duplicateGroups by remember { mutableStateOf<List<DuplicateGroup>?>(null) }
    var isScanningDups by remember { mutableStateOf(false) }
    var isRefreshing by remember { mutableStateOf(false) }
    var actionItem by remember { mutableStateOf<FileItem?>(null) }
    var renameTarget by remember { mutableStateOf<FileItem?>(null) }
    var mediaInfo by remember { mutableStateOf<MediaMetadataInfo?>(null) }
    var clipboardFile by remember { mutableStateOf<Pair<FileItem, Boolean>?>(null) } // item to isMove
    var vaultUnlocked by remember { mutableStateOf(false) }
    var showVaultPinPrompt by remember { mutableStateOf(false) }
    var previewMediaIndex by remember { mutableStateOf<Int?>(null) }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pendingSrtVideo by remember { mutableStateOf<File?>(null) }
    var srtBurnInPrompt by remember { mutableStateOf<Pair<File, Uri>?>(null) }
    var activeBgJobLabel by remember { mutableStateOf<String?>(null) }
    var activeBgProgressPct by remember { mutableIntStateOf(-1) }
    var showEmptyTrashConfirm by remember { mutableStateOf(false) }

    val srtPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val targetVideo = pendingSrtVideo
        pendingSrtVideo = null
        if (uri != null && targetVideo != null) {
            srtBurnInPrompt = targetVideo to uri
        }
    }

    val vaultLockEnabled by prefs.vaultLockEnabled.collectAsState()
    val vaultEncryptFiles by prefs.vaultEncryptFiles.collectAsState()
    val inSelectionMode = selectedPaths.isNotEmpty()

    val previewableMedia = remember(files) {
        files.filter {
            if (it.isDirectory) return@filter false
            val actualExt = File(VaultCryptoHelper.displayName(it.file)).extension.lowercase()
            actualExt in FileManagerRepository.IMAGE_EXTS ||
                actualExt in FileManagerRepository.VIDEO_EXTS
        }
    }

    fun refresh() { refreshTick++ }

    fun openFileExternalOrVault(item: FileItem) {
        if (VaultCryptoHelper.isEncryptedVaultFile(item.file)) {
            scope.launch {
                val decrypted = runCatching {
                    withContext(Dispatchers.IO) { VaultCryptoHelper.decryptToEphemeralCache(context, item.file) }
                }.getOrNull()
                if (decrypted != null) {
                    FormatUtils.openFileWithBuiltInViewer(context, decrypted)
                } else {
                    Toast.makeText(context, "Failed to decrypt vault file", Toast.LENGTH_SHORT).show()
                }
            }
        } else {
            FormatUtils.openFileWithBuiltInViewer(context, item.file)
        }
    }

    fun moveItemToVault(file: File) {
        scope.launch {
            withContext(Dispatchers.IO) {
                if (vaultEncryptFiles && !file.isDirectory) {
                    VaultCryptoHelper.encryptIntoVault(file, repo.vaultDir)
                } else {
                    repo.copyOrMove(file, repo.vaultDir, isMove = true)
                }
            }
            refresh()
        }
    }

    fun restoreItemFromVault(file: File) {
        scope.launch {
            withContext(Dispatchers.IO) {
                if (VaultCryptoHelper.isEncryptedVaultFile(file)) {
                    VaultCryptoHelper.decryptFile(file, repo.rootDir, deleteSource = true)
                } else {
                    repo.copyOrMove(file, repo.rootDir, isMove = true)
                }
            }
            refresh()
        }
    }

    fun openFileOrPreview(item: FileItem) {
        if (inSelectionMode) {
            selectedPaths = if (selectedPaths.contains(item.path)) selectedPaths - item.path else selectedPaths + item.path
            return
        }
        if (item.isDirectory) {
            currentDir = item.file
            return
        }
        val idx = previewableMedia.indexOfFirst { it.path == item.path }
        if (idx >= 0) {
            previewMediaIndex = idx
        } else if (VaultCryptoHelper.isEncryptedVaultFile(item.file)) {
            openFileExternalOrVault(item)
        } else {
            FormatUtils.openFileWithBuiltInViewer(context, item.file)
        }
    }

    fun openVaultCategory() {
        if (!vaultLockEnabled && !prefs.hasVaultPin()) {
            category = FileCategory.VAULT
            return
        }
        if (vaultUnlocked) {
            category = FileCategory.VAULT
            return
        }
        VaultAuthHelper.authenticate(
            context = context,
            prefs = prefs,
            onAuthenticated = {
                vaultUnlocked = true
                category = FileCategory.VAULT
            },
            onRequestPinFallback = { showVaultPinPrompt = true },
            onError = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
        )
    }

    BackHandler(enabled = inSelectionMode) {
        selectedPaths = emptySet()
    }

    BackHandler(enabled = !inSelectionMode && category == FileCategory.FOLDERS && currentDir != repo.rootDir) {
        currentDir = currentDir.parentFile ?: repo.rootDir
    }

    LaunchedEffect(category, currentDir, sortBy, pinnedPaths, searchQuery, refreshTick) {
        isRefreshing = true
        files = repo.listFiles(category, currentDir, sortBy, pinnedPaths, searchQuery)
        isRefreshing = false
    }

    // Import files from system picker
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            scope.launch {
                withContext(Dispatchers.IO) {
                    uris.forEach { uri ->
                        val rawName = resolveUriDisplayName(context, uri)
                        val safeName = rawName?.let { SecurityPrivacyHelper.isValidSingleSegmentName(it) }
                            ?: "imported_${System.currentTimeMillis()}"
                        val dest = repo.uniqueDestFile(currentDir, safeName)
                        if (SecurityPrivacyHelper.isInsideDirectory(dest, currentDir)) {
                            context.contentResolver.openInputStream(uri)?.use { input ->
                                FileOutputStream(dest).use { out -> input.copyTo(out) }
                            }
                        }
                    }
                }
                refresh()
            }
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) showRecorderDialog = true
        else Toast.makeText(context, "Microphone permission required", Toast.LENGTH_SHORT).show()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        // Header + Top Actions (or Multi-Select Batch Bar)
        if (inSelectionMode) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = BrandTeal.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, BrandTeal.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { selectedPaths = emptySet() }) {
                        Icon(Icons.Rounded.Close, contentDescription = "Cancel selection")
                    }
                    Text(
                        "${selectedPaths.size} selected",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = {
                        selectedPaths = if (selectedPaths.size == files.size) emptySet() else files.map { it.path }.toSet()
                    }) {
                        Icon(Icons.Rounded.SelectAll, contentDescription = "Select All")
                    }
                    IconButton(onClick = {
                        val targets = files.filter { selectedPaths.contains(it.path) }.map { it.file }
                        selectedPaths = emptySet()
                        scope.launch {
                            repo.compressToZip(targets, File(currentDir, "archive_${System.currentTimeMillis()}.zip"))
                            refresh()
                            Toast.makeText(context, "Zipped ${targets.size} items", Toast.LENGTH_SHORT).show()
                        }
                    }) {
                        Icon(Icons.Rounded.Archive, contentDescription = "Zip Selected")
                    }
                    IconButton(onClick = {
                        val targets = files.filter { selectedPaths.contains(it.path) }.map { it.file }
                        selectedPaths = emptySet()
                        if (category == FileCategory.VAULT) {
                            targets.forEach { restoreItemFromVault(it) }
                            Toast.makeText(context, "Restored ${targets.size} items", Toast.LENGTH_SHORT).show()
                        } else {
                            targets.forEach { moveItemToVault(it) }
                            Toast.makeText(context, "Moved ${targets.size} items to Vault", Toast.LENGTH_SHORT).show()
                        }
                    }) {
                        Icon(
                            if (category == FileCategory.VAULT) Icons.Rounded.LockOpen else Icons.Rounded.Lock,
                            contentDescription = "Vault Selected",
                            tint = BrandTeal
                        )
                    }
                    IconButton(onClick = {
                        val targets = files.filter { selectedPaths.contains(it.path) }.map { it.file }
                        selectedPaths = emptySet()
                        targets.forEach { repo.moveToTrash(it) }
                        refresh()
                    }) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete Selected", tint = ErrorRed)
                    }
                }
            }
        } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (category == FileCategory.FOLDERS && currentDir != repo.rootDir) {
                IconButton(onClick = { currentDir = currentDir.parentFile ?: repo.rootDir }) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Up")
                }
            }
            Text(
                text = if (category == FileCategory.FOLDERS && currentDir != repo.rootDir) currentDir.name else stringResource(R.string.folders_title),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (category == FileCategory.TRASH && files.isNotEmpty()) {
                TextButton(onClick = { showEmptyTrashConfirm = true }) {
                    Text(stringResource(R.string.empty_trash), color = ErrorRed)
                }
            }
            if (clipboardFile != null && category == FileCategory.FOLDERS) {
                TextButton(onClick = {
                    val (src, isMove) = clipboardFile!!
                    repo.copyOrMove(src.file, currentDir, isMove)
                    clipboardFile = null
                    refresh()
                }) {
                    Text(stringResource(R.string.paste), color = BrandTeal)
                }
            }
            val customSafUri by prefs.customSafTreeUri.collectAsState()
            if (customSafUri.isNotBlank()) {
                IconButton(onClick = {
                    runCatching {
                        val treeUri = Uri.parse(customSafUri)
                        val docId = android.provider.DocumentsContract.getTreeDocumentId(treeUri)
                        val docUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        val openIntent = android.content.Intent(android.content.Intent.ACTION_VIEW)
                            .setDataAndType(docUri, android.provider.DocumentsContract.Document.MIME_TYPE_DIR)
                            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        context.startActivity(openIntent)
                    }.onFailure {
                        Toast.makeText(context, R.string.open_saf_folder, Toast.LENGTH_SHORT).show()
                    }
                }) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = stringResource(R.string.open_saf_folder), tint = BrandTeal)
                }
            }
            IconButton(onClick = { prefs.setGridView(!isGrid) }) {
                Icon(if (isGrid) Icons.AutoMirrored.Rounded.ViewList else Icons.Rounded.GridView, contentDescription = "Toggle View")
            }
            Box {
                IconButton(onClick = { showSortMenu = true }) {
                    Icon(Icons.AutoMirrored.Rounded.Sort, contentDescription = "Sort")
                }
                DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                    SortBy.entries.forEach { s ->
                        DropdownMenuItem(
                            text = { Text(s.name) },
                            onClick = { prefs.setSortBy(s); showSortMenu = false },
                            trailingIcon = {
                                if (sortBy == s) Icon(Icons.Rounded.Check, contentDescription = null, tint = BrandTeal)
                            }
                        )
                    }
                }
            }
        }
        }

        // Quick Tools Row
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                AssistChip(
                    onClick = { showNewFolderDialog = true },
                    label = { Text(stringResource(R.string.create_folder)) },
                    leadingIcon = { Icon(Icons.Rounded.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp)) }
                )
            }
            item {
                AssistChip(
                    onClick = { importLauncher.launch(arrayOf("*/*")) },
                    label = { Text("Import") },
                    leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp)) }
                )
            }
            item {
                AssistChip(
                    onClick = {
                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                            showRecorderDialog = true
                        } else {
                            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    label = { Text(stringResource(R.string.record_audio)) },
                    leadingIcon = { Icon(Icons.Rounded.Mic, contentDescription = null, modifier = Modifier.size(18.dp)) }
                )
            }
            item {
                AssistChip(
                    onClick = {
                        scope.launch {
                            isScanningDups = true
                            duplicateGroups = repo.scanDuplicates()
                            isScanningDups = false
                        }
                    },
                    label = { Text(stringResource(R.string.find_duplicates)) },
                    leadingIcon = { Icon(Icons.Rounded.FindInPage, contentDescription = null, modifier = Modifier.size(18.dp)) }
                )
            }
            if (category == FileCategory.TRASH && files.isNotEmpty()) {
                item {
                    AssistChip(
                        onClick = { repo.emptyTrash(); refresh() },
                        label = { Text(stringResource(R.string.empty_trash), color = ErrorRed) },
                        leadingIcon = { Icon(Icons.Rounded.DeleteForever, contentDescription = null, tint = ErrorRed, modifier = Modifier.size(18.dp)) }
                    )
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        // Search Box
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text(stringResource(R.string.nav_search)) },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(Icons.Rounded.Close, contentDescription = null)
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(8.dp))

        // Category Filter Bar
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val cats = listOf(
                FileCategory.FOLDERS to R.string.cat_folders,
                FileCategory.VIDEOS to R.string.cat_videos,
                FileCategory.AUDIO to R.string.cat_audio,
                FileCategory.IMAGES to R.string.cat_images,
                FileCategory.DOCUMENTS to R.string.cat_docs,
                FileCategory.ARCHIVES to R.string.cat_archives,
                FileCategory.VAULT to R.string.cat_vault,
                FileCategory.TRASH to R.string.cat_trash
            )
            items(cats) { (cat, resId) ->
                FilterChip(
                    selected = category == cat,
                    onClick = {
                        if (cat == FileCategory.VAULT) openVaultCategory() else category = cat
                    },
                    leadingIcon = if (cat == FileCategory.VAULT) {
                        { Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    } else null,
                    label = { Text(stringResource(resId)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = BrandTeal,
                        selectedLabelColor = Color.White
                    )
                )
            }
        }

        if (isScanningDups) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp), color = BrandTeal)
        }

        if (activeBgJobLabel != null) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = BrandTeal.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, BrandTeal.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            activeBgJobLabel!!,
                            style = MaterialTheme.typography.labelLarge,
                            color = BrandTeal,
                            modifier = Modifier.weight(1f)
                        )
                        if (activeBgProgressPct >= 0) {
                            Text("${activeBgProgressPct}%", style = MaterialTheme.typography.labelMedium, color = BrandTeal)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    if (activeBgProgressPct >= 0) {
                        LinearProgressIndicator(
                            progress = { activeBgProgressPct / 100f },
                            modifier = Modifier.fillMaxWidth(),
                            color = BrandTeal
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = BrandTeal)
                    }
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = { refresh() },
            modifier = Modifier.weight(1f)
        ) {
            AnimatedContent(
                targetState = Triple(files.isEmpty(), isGrid, category),
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                label = "folders_content_transition",
                modifier = Modifier.fillMaxSize()
            ) { (isEmpty, gridMode, _) ->
                if (isEmpty) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(64.dp), tint = BrandTeal.copy(alpha = 0.55f))
                            Spacer(Modifier.height(8.dp))
                            Text(stringResource(R.string.empty_folder), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else if (gridMode) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 24.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(files, key = { it.path }) { item ->
                            FileGridCard(
                                item = item,
                                hideExtension = hideExt,
                                isSelected = selectedPaths.contains(item.path),
                                modifier = Modifier.animateItem(),
                                onClick = { openFileOrPreview(item) },
                                onLongClick = { selectedPaths = selectedPaths + item.path },
                                onMore = { actionItem = item }
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 24.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(files, key = { it.path }) { item ->
                            FileRowCard(
                                item = item,
                                hideExtension = hideExt,
                                isSelected = selectedPaths.contains(item.path),
                                modifier = Modifier.animateItem(),
                                onClick = { openFileOrPreview(item) },
                                onLongClick = { selectedPaths = selectedPaths + item.path },
                                onMore = { actionItem = item }
                            )
                        }
                    }
                }
            }
        }
    }

    // File Action Bottom Sheet
    actionItem?.let { item ->
        ModalBottomSheet(onDismissRequest = { actionItem = null }) {
            Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) {
                Text(item.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(10.dp))

                if (category == FileCategory.TRASH) {
                    SheetAction(Icons.Rounded.Restore, stringResource(R.string.restore)) {
                        repo.restoreFromTrash(item.file); actionItem = null; refresh()
                    }
                    SheetAction(Icons.Rounded.DeleteForever, stringResource(R.string.delete), ErrorRed) {
                        repo.deletePermanently(item.file); actionItem = null; refresh()
                    }
                } else {
                    if (!item.isDirectory) {
                        SheetAction(Icons.AutoMirrored.Rounded.OpenInNew, "Open") {
                            actionItem = null
                            openFileExternalOrVault(item)
                        }
                        if (item.extension in FileManagerRepository.VIDEO_EXTS) {
                            SheetAction(Icons.Rounded.ContentCut, stringResource(R.string.edit_video)) {
                                FormatUtils.openVideoEditor(context, item.file); actionItem = null
                            }
                        }
                        if (item.extension in FileManagerRepository.IMAGE_EXTS && item.extension != "gif") {
                            SheetAction(Icons.Rounded.Tune, stringResource(R.string.edit_image)) {
                                FormatUtils.openImageEditor(context, item.file); actionItem = null
                            }
                        }
                        if (item.extension in FileManagerRepository.VIDEO_EXTS || item.extension in FileManagerRepository.AUDIO_EXTS) {
                            val isVid = item.extension in FileManagerRepository.VIDEO_EXTS
                            if (isVid) {
                                SheetAction(Icons.Rounded.Subtitles, stringResource(R.string.add_subtitles_srt), BrandTeal) {
                                    pendingSrtVideo = item.file
                                    actionItem = null
                                    srtPickerLauncher.launch(arrayOf("*/*"))
                                }
                            }
                            SheetAction(Icons.Rounded.GraphicEq, stringResource(R.string.remove_music)) {
                                val target = item.file
                                actionItem = null
                                scope.launch {
                                    activeBgProgressPct = -1
                                    activeBgJobLabel = "Removing music: ${target.name}"
                                    val meta = FFmpegMuxer.probeMedia(target)
                                    val out = File(target.parentFile, "${target.nameWithoutExtension}_vocals.${target.extension}")
                                    val spleeterUrl = prefs.customSpleeterUrl.value
                                    val res = if (spleeterUrl.isNotBlank()) {
                                        val remote = FFmpegMuxer.separateWithCustomSpleeter(target, out, spleeterUrl, keepVocals = true)
                                        if (remote.isSuccess) remote else FFmpegMuxer.withLiveFfmpegProgress(meta.durationSec, { activeBgProgressPct = it }) {
                                            FFmpegMuxer.removeMusicKeepVocals(target.absolutePath, out.absolutePath, isVideo = isVid)
                                        }
                                    } else {
                                        FFmpegMuxer.withLiveFfmpegProgress(meta.durationSec, { activeBgProgressPct = it }) {
                                            FFmpegMuxer.removeMusicKeepVocals(target.absolutePath, out.absolutePath, isVideo = isVid)
                                        }
                                    }
                                    activeBgJobLabel = null
                                    res.onSuccess {
                                        refresh()
                                        Toast.makeText(context, "Saved: ${it.name}", Toast.LENGTH_SHORT).show()
                                    }.onFailure {
                                        Toast.makeText(context, it.message ?: "Failed", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                            SheetAction(Icons.Rounded.MusicNote, stringResource(R.string.remove_vocals)) {
                                val target = item.file
                                actionItem = null
                                scope.launch {
                                    activeBgProgressPct = -1
                                    activeBgJobLabel = "Removing vocals: ${target.name}"
                                    val meta = FFmpegMuxer.probeMedia(target)
                                    val out = File(target.parentFile, "${target.nameWithoutExtension}_instrumental.${target.extension}")
                                    val spleeterUrl = prefs.customSpleeterUrl.value
                                    val res = if (spleeterUrl.isNotBlank()) {
                                        val remote = FFmpegMuxer.separateWithCustomSpleeter(target, out, spleeterUrl, keepVocals = false)
                                        if (remote.isSuccess) remote else FFmpegMuxer.withLiveFfmpegProgress(meta.durationSec, { activeBgProgressPct = it }) {
                                            FFmpegMuxer.removeVocalsKeepMusic(target.absolutePath, out.absolutePath, isVideo = isVid)
                                        }
                                    } else {
                                        FFmpegMuxer.withLiveFfmpegProgress(meta.durationSec, { activeBgProgressPct = it }) {
                                            FFmpegMuxer.removeVocalsKeepMusic(target.absolutePath, out.absolutePath, isVideo = isVid)
                                        }
                                    }
                                    activeBgJobLabel = null
                                    res.onSuccess {
                                        refresh()
                                        Toast.makeText(context, "Saved: ${it.name}", Toast.LENGTH_SHORT).show()
                                    }.onFailure {
                                        Toast.makeText(context, it.message ?: "Failed", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                            SheetAction(Icons.Rounded.Info, stringResource(R.string.media_info)) {
                                val target = item.file
                                actionItem = null
                                scope.launch { mediaInfo = FFmpegMuxer.probeMedia(target) }
                            }
                        }
                        if (item.extension == "zip") {
                            SheetAction(Icons.Rounded.FolderZip, stringResource(R.string.extract_zip)) {
                                val target = item.file
                                actionItem = null
                                scope.launch {
                                    repo.extractZip(target, File(target.parentFile, target.nameWithoutExtension))
                                    refresh()
                                }
                            }
                        }
                        SheetAction(Icons.Rounded.Share, stringResource(R.string.share)) {
                            FormatUtils.shareFile(context, item.file); actionItem = null
                        }
                        if (!VaultCryptoHelper.isEncryptedVaultFile(item.file)) {
                            SheetAction(Icons.Rounded.SaveAlt, stringResource(R.string.save_to_device), BrandTeal) {
                                val target = item.file
                                actionItem = null
                                scope.launch {
                                    val res = withContext(Dispatchers.IO) {
                                        PublicMediaExporter.exportToDevice(context, target, prefs.publicFolderName.value)
                                    }
                                    res.onSuccess { folder ->
                                        Toast.makeText(context, "Saved to $folder", Toast.LENGTH_SHORT).show()
                                    }.onFailure { err ->
                                        Toast.makeText(context, err.message ?: "Save failed", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        }
                    }
                    SheetAction(Icons.Rounded.Archive, stringResource(R.string.compress_zip)) {
                        val target = item.file
                        actionItem = null
                        scope.launch {
                            repo.compressToZip(listOf(target), File(target.parentFile, "${target.nameWithoutExtension}.zip"))
                            refresh()
                        }
                    }
                    SheetAction(Icons.Rounded.PushPin, if (item.isPinned) "Unpin" else "Pin") {
                        prefs.togglePin(item.path); actionItem = null; refresh()
                    }
                    SheetAction(Icons.Rounded.DriveFileRenameOutline, stringResource(R.string.rename)) {
                        renameTarget = item; actionItem = null
                    }
                    SheetAction(Icons.Rounded.ContentCopy, stringResource(R.string.copy)) {
                        clipboardFile = item to false; actionItem = null
                    }
                    SheetAction(Icons.AutoMirrored.Rounded.DriveFileMove, stringResource(R.string.move)) {
                        clipboardFile = item to true; actionItem = null
                    }
                    if (category == FileCategory.VAULT) {
                        SheetAction(Icons.Rounded.LockOpen, "Restore from Private Vault") {
                            actionItem = null
                            restoreItemFromVault(item.file)
                        }
                    } else {
                        SheetAction(Icons.Rounded.Lock, "Move to Private Vault", BrandTeal) {
                            actionItem = null
                            moveItemToVault(item.file)
                        }
                    }
                    SheetAction(Icons.Rounded.DeleteOutline, stringResource(R.string.delete), ErrorRed) {
                        repo.moveToTrash(item.file); actionItem = null; refresh()
                    }
                }
                Spacer(Modifier.height(18.dp))
            }
        }
    }

    // Create Folder Dialog
    if (showNewFolderDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text(stringResource(R.string.create_folder)) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.folder_name)) },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (name.isNotBlank()) {
                        repo.createFolder(currentDir, name)
                        showNewFolderDialog = false
                        refresh()
                    }
                }) { Text(stringResource(R.string.create)) }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    // Rename Dialog
    renameTarget?.let { target ->
        var newName by remember { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(stringResource(R.string.rename)) },
            text = {
                OutlinedTextField(value = newName, onValueChange = { newName = it }, singleLine = true)
            },
            confirmButton = {
                TextButton(onClick = {
                    if (newName.isNotBlank()) {
                        repo.renameFile(target.file, newName)
                        renameTarget = null
                        refresh()
                    }
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    // Audio Recorder Dialog
    if (showRecorderDialog) {
        AudioRecorderDialog(
            outputDir = currentDir,
            repo = repo,
            onDismiss = { showRecorderDialog = false },
            onSaved = { showRecorderDialog = false; refresh() }
        )
    }

    // FFprobe Media Metadata Dialog
    mediaInfo?.let { info ->
        AlertDialog(
            onDismissRequest = { mediaInfo = null },
            title = { Text(stringResource(R.string.media_info)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("File: ${info.fileName}")
                    Text("Size: ${FormatUtils.formatBytes(info.sizeBytes)}")
                    info.formatName?.let { Text("Container: $it") }
                    Text("Duration: ${FormatUtils.formatDuration(info.durationSec)}")
                    info.bitRate?.let { Text("Bitrate: ${it / 1000} kbps") }
                    info.videoCodec?.let { Text("Video: $it (${info.resolution ?: "-"})") }
                    info.audioCodec?.let { Text("Audio: $it (${info.sampleRate ?: "-"} Hz, ${info.channels ?: "-"} ch)") }
                }
            },
            confirmButton = {
                TextButton(onClick = { mediaInfo = null }) { Text(stringResource(R.string.close)) }
            }
        )
    }

    // Duplicate Files Dialog
    duplicateGroups?.let { groups ->
        AlertDialog(
            onDismissRequest = { duplicateGroups = null },
            title = { Text(stringResource(R.string.find_duplicates)) },
            text = {
                if (groups.isEmpty()) {
                    Text("No duplicate files found in My Files.")
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(groups) { g ->
                            Column {
                                Text(
                                    "${g.files.size} copies · ${FormatUtils.formatBytes(g.sizeBytes)} each",
                                    fontWeight = FontWeight.Bold,
                                    color = WarningOrange
                                )
                                g.files.forEachIndexed { idx, f ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            f.name,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                        if (idx > 0) {
                                            IconButton(onClick = {
                                                repo.moveToTrash(f.file)
                                                duplicateGroups = groups.mapNotNull { grp ->
                                                    val rem = grp.files.filter { it.path != f.path }
                                                    if (rem.size > 1) grp.copy(files = rem) else null
                                                }
                                                refresh()
                                            }) {
                                                Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = ErrorRed)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { duplicateGroups = null }) { Text(stringResource(R.string.close)) }
            }
        )
    }

    if (showVaultPinPrompt) {
        VaultPinVerifyDialog(
            prefs = prefs,
            onDismiss = { showVaultPinPrompt = false },
            onUnlocked = {
                showVaultPinPrompt = false
                vaultUnlocked = true
                category = FileCategory.VAULT
            }
        )
    }

    previewMediaIndex?.let { startIdx ->
        MediaPreviewDialog(
            mediaItems = previewableMedia,
            initialIndex = startIdx,
            onDismiss = { previewMediaIndex = null },
            onOpenFullPlayer = { item ->
                previewMediaIndex = null
                openFileExternalOrVault(item)
            },
            onShare = { item ->
                if (VaultCryptoHelper.isEncryptedVaultFile(item.file)) {
                    scope.launch {
                        val dec = withContext(Dispatchers.IO) {
                            runCatching { VaultCryptoHelper.decryptToEphemeralCache(context, item.file) }.getOrNull()
                        }
                        if (dec != null) FormatUtils.shareFile(context, dec)
                    }
                } else {
                    FormatUtils.shareFile(context, item.file)
                }
            },
            onSaveToDevice = { item ->
                scope.launch {
                    val res = withContext(Dispatchers.IO) {
                        val target = if (VaultCryptoHelper.isEncryptedVaultFile(item.file)) {
                            VaultCryptoHelper.decryptToEphemeralCache(context, item.file)
                        } else item.file
                        PublicMediaExporter.exportToDevice(context, target, prefs.publicFolderName.value)
                    }
                    res.onSuccess { folder ->
                        Toast.makeText(context, "Saved to $folder", Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(context, err.message ?: "Save failed", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onMoveToVault = { item ->
                moveItemToVault(item.file)
                previewMediaIndex = null
                Toast.makeText(context, "Moved to Private Vault", Toast.LENGTH_SHORT).show()
            },
            onDelete = { item ->
                repo.moveToTrash(item.file)
                previewMediaIndex = null
                refresh()
            }
        )
    }

    srtBurnInPrompt?.let { (videoFile, subUri) ->
        AlertDialog(
            onDismissRequest = { srtBurnInPrompt = null },
            title = { Text("Add Subtitles (.srt)") },
            text = { Text("Choose soft subtitle track (instant, toggleable in player) or burn subtitles directly onto the video.") },
            confirmButton = {
                TextButton(onClick = {
                    srtBurnInPrompt = null
                    scope.launch {
                        val tmpSub = File(context.cacheDir, "sub_${System.currentTimeMillis()}.srt")
                        withContext(Dispatchers.IO) {
                            context.contentResolver.openInputStream(subUri)?.use { inp -> tmpSub.outputStream().use { inp.copyTo(it) } }
                        }
                        val out = File(videoFile.parentFile, "${videoFile.nameWithoutExtension}_sub.mp4")
                        val res = FFmpegMuxer.addSubtitlesToVideo(videoFile.absolutePath, tmpSub.absolutePath, out.absolutePath, burnIn = false)
                        tmpSub.delete()
                        res.onSuccess { saved ->
                            refresh()
                            Toast.makeText(context, "Added soft subtitles: ${saved.name}", Toast.LENGTH_SHORT).show()
                        }.onFailure { err ->
                            Toast.makeText(context, err.message ?: "Failed", Toast.LENGTH_SHORT).show()
                        }
                    }
                }) { Text("Soft Track (Fast)", color = BrandTeal) }
            },
            dismissButton = {
                TextButton(onClick = {
                    srtBurnInPrompt = null
                    scope.launch {
                        activeBgProgressPct = -1
                        activeBgJobLabel = "Burning subtitles onto ${videoFile.name}"
                        val meta = FFmpegMuxer.probeMedia(videoFile)
                        val tmpSub = File(context.cacheDir, "sub_${System.currentTimeMillis()}.srt")
                        withContext(Dispatchers.IO) {
                            context.contentResolver.openInputStream(subUri)?.use { inp -> tmpSub.outputStream().use { inp.copyTo(it) } }
                        }
                        val out = File(videoFile.parentFile, "${videoFile.nameWithoutExtension}_sub_burned.mp4")
                        val res = FFmpegMuxer.withLiveFfmpegProgress(meta.durationSec, { activeBgProgressPct = it }) {
                            FFmpegMuxer.addSubtitlesToVideo(videoFile.absolutePath, tmpSub.absolutePath, out.absolutePath, burnIn = true)
                        }
                        tmpSub.delete()
                        activeBgJobLabel = null
                        res.onSuccess { saved ->
                            refresh()
                            Toast.makeText(context, "Burned subtitles: ${saved.name}", Toast.LENGTH_SHORT).show()
                        }.onFailure { err ->
                            Toast.makeText(context, err.message ?: "Failed", Toast.LENGTH_SHORT).show()
                        }
                    }
                }) { Text("Burn-In") }
            }
        )
    }

    if (showEmptyTrashConfirm) {
        AlertDialog(
            onDismissRequest = { showEmptyTrashConfirm = false },
            title = { Text(stringResource(R.string.empty_trash)) },
            text = { Text("Permanently delete all items in Trash? This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    repo.emptyTrash()
                    showEmptyTrashConfirm = false
                    refresh()
                    Toast.makeText(context, "Trash emptied", Toast.LENGTH_SHORT).show()
                }) { Text(stringResource(R.string.delete), color = ErrorRed) }
            },
            dismissButton = {
                TextButton(onClick = { showEmptyTrashConfirm = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

@Composable
private fun SheetAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = tint)
        Spacer(Modifier.width(14.dp))
        Text(label, color = tint, style = MaterialTheme.typography.bodyLarge)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRowCard(
    item: FileItem,
    hideExtension: Boolean,
    isSelected: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onMore: () -> Unit
) {
    val cleanName = VaultCryptoHelper.displayName(item.file)
    val displayName = if (!item.isDirectory && hideExtension) File(cleanName).nameWithoutExtension else cleanName
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isSelected) BrandTeal.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (isSelected) 2.dp else 1.dp, if (isSelected) BrandTeal else MaterialTheme.colorScheme.outline),
        shadowElevation = 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FileThumbnail(item, modifier = Modifier.size(44.dp))
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (item.isPinned) {
                        Icon(Icons.Rounded.PushPin, contentDescription = null, tint = BrandTeal, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    text = if (item.isDirectory) "${item.childCount} items" else FormatUtils.formatBytes(item.sizeBytes),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.68f)
                )
            }
            IconButton(onClick = onMore) {
                Icon(Icons.Rounded.MoreVert, contentDescription = "More")
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileGridCard(
    item: FileItem,
    hideExtension: Boolean,
    isSelected: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onMore: () -> Unit
) {
    val cleanName = VaultCryptoHelper.displayName(item.file)
    val displayName = if (!item.isDirectory && hideExtension) File(cleanName).nameWithoutExtension else cleanName
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (isSelected) BrandTeal.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (isSelected) 2.dp else 1.dp, if (isSelected) BrandTeal else MaterialTheme.colorScheme.outline),
        shadowElevation = 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        Column(modifier = Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(modifier = Modifier.fillMaxWidth()) {
                FileThumbnail(item, modifier = Modifier.size(56.dp).align(Alignment.Center))
                IconButton(onClick = onMore, modifier = Modifier.align(Alignment.TopEnd).size(24.dp)) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = "More", modifier = Modifier.size(16.dp))
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(displayName, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun FileThumbnail(item: FileItem, modifier: Modifier = Modifier) {
    if (!item.isDirectory && item.extension in FileManagerRepository.IMAGE_EXTS) {
        AsyncImage(
            model = item.file,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier.clip(RoundedCornerShape(10.dp))
        )
    } else {
        val (icon, tint) = when {
            item.isDirectory -> Icons.Rounded.Folder to BrandTeal
            item.extension in FileManagerRepository.VIDEO_EXTS -> Icons.Rounded.VideoFile to BrandTeal
            item.extension in FileManagerRepository.AUDIO_EXTS -> Icons.Rounded.AudioFile to Color(0xFFE78A3C)
            item.extension == "pdf" -> Icons.Rounded.PictureAsPdf to ErrorRed
            item.extension in FileManagerRepository.ARCHIVE_EXTS -> Icons.Rounded.FolderZip to Color(0xFFE5A000)
            else -> Icons.Rounded.Description to Color(0xFF5C86C9)
        }
        Box(
            modifier = modifier
                .clip(RoundedCornerShape(10.dp))
                .background(tint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = tint)
        }
    }
}

@Composable
private fun AudioRecorderDialog(
    outputDir: File,
    repo: FileManagerRepository,
    onDismiss: () -> Unit,
    onSaved: () -> Unit
) {
    var isRecording by remember { mutableStateOf(false) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var outFile by remember { mutableStateOf<File?>(null) }
    val context = LocalContext.current

    DisposableEffect(Unit) {
        onDispose {
            runCatching { recorder?.stop() }
            runCatching { recorder?.release() }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.record_audio)) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Icon(
                    Icons.Rounded.Mic,
                    contentDescription = null,
                    modifier = Modifier.size(56.dp),
                    tint = if (isRecording) ErrorRed else BrandTeal
                )
                Spacer(Modifier.height(8.dp))
                Text(if (isRecording) "Recording… (${outFile?.name})" else "Tap Start to record AAC audio")
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (!isRecording) {
                        val f = File(outputDir, "Voice_${System.currentTimeMillis()}.m4a")
                        runCatching {
                            val rec = repo.createMediaRecorder(f)
                            rec.start()
                            outFile = f
                            recorder = rec
                            isRecording = true
                        }.onFailure { err ->
                            runCatching { f.delete() }
                            Toast.makeText(context, err.message ?: "Unable to start recorder", Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        runCatching { recorder?.stop() }
                        runCatching { recorder?.release() }
                        recorder = null
                        isRecording = false
                        onSaved()
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = if (isRecording) ErrorRed else BrandTeal)
            ) {
                Text(if (isRecording) "Stop & Save" else "Start", color = Color.White)
            }
        },
        dismissButton = {
            TextButton(onClick = {
                if (isRecording) {
                    runCatching { recorder?.stop() }
                    runCatching { recorder?.release() }
                    outFile?.delete()
                }
                onDismiss()
            }) { Text(stringResource(R.string.cancel)) }
        }
    )
}

private fun resolveUriDisplayName(context: android.content.Context, uri: Uri): String? {
    return context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
    }
}
