package com.unidown.app

import android.Manifest
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.unidown.app.data.db.DownloadStatus
import com.unidown.app.engine.security.SecurityPrivacyHelper
import com.unidown.app.engine.security.VaultAuthHelper
import com.unidown.app.ui.downloads.DownloadsScreen
import com.unidown.app.ui.folders.FoldersScreen
import com.unidown.app.ui.search.SearchScreen
import com.unidown.app.ui.settings.LauncherIconHelper
import com.unidown.app.ui.settings.SettingsScreen
import com.unidown.app.ui.theme.BrandTeal
import com.unidown.app.ui.theme.DarkBackground
import com.unidown.app.ui.theme.UniDownTheme
import com.unidown.app.R
import kotlinx.coroutines.delay
import java.util.Locale

enum class MainTab { SEARCH, DOWNLOADS, FOLDERS, SETTINGS }

class MainActivity : AppCompatActivity() {

    private var incomingSharedUrl = mutableStateOf<String?>(null)
    private var requestedTab = mutableStateOf<MainTab?>(null)

    private val notifPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        setContent {
            val prefs = UniDownApp.instance.prefs
            val themeMode by prefs.themeMode.collectAsState()
            val language by prefs.language.collectAsState()
            val onboardingDone by prefs.onboardingDone.collectAsState()
            val screenPrivacyEnabled by prefs.screenPrivacyEnabled.collectAsState()
            val appLockEnabled by prefs.appLockEnabled.collectAsState()

            var appUnlocked by remember { mutableStateOf(!prefs.appLockEnabled.value) }
            var backgroundedAtMs by remember { mutableLongStateOf(0L) }
            var showPinFallbackDialog by remember { mutableStateOf(false) }
            var pinInput by remember { mutableStateOf("") }
            var pinError by remember { mutableStateOf<String?>(null) }
            var lockError by remember { mutableStateOf<String?>(null) }

            val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner, appLockEnabled) {
                val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                    if (!appLockEnabled) {
                        appUnlocked = true
                        return@LifecycleEventObserver
                    }
                    when (event) {
                        androidx.lifecycle.Lifecycle.Event.ON_STOP -> {
                            if (!isChangingConfigurations) {
                                backgroundedAtMs = SystemClock.elapsedRealtime()
                            }
                        }
                        androidx.lifecycle.Lifecycle.Event.ON_START -> {
                            if (backgroundedAtMs > 0L && (SystemClock.elapsedRealtime() - backgroundedAtMs) > 10_000L) {
                                appUnlocked = false
                            }
                            backgroundedAtMs = 0L
                        }
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            LaunchedEffect(language) {
                applyLocale(language)
            }
            LaunchedEffect(screenPrivacyEnabled) {
                SecurityPrivacyHelper.applySecureFlag(this@MainActivity, screenPrivacyEnabled)
            }

            UniDownTheme(themeMode = themeMode, languageCode = language) {
                var showSplash by remember { mutableStateOf(true) }
                LaunchedEffect(Unit) {
                    delay(180)
                    showSplash = false
                }

                val triggerUnlock = {
                    lockError = null
                    VaultAuthHelper.authenticate(
                        context = this@MainActivity,
                        prefs = prefs,
                        title = "Unlock UNI-Down",
                        subtitle = "Verify your identity to continue",
                        onAuthenticated = { appUnlocked = true },
                        onRequestPinFallback = {
                            pinInput = ""
                            pinError = null
                            showPinFallbackDialog = true
                        },
                        onError = { lockError = it }
                    )
                }

                LaunchedEffect(appLockEnabled, appUnlocked, showSplash) {
                    if (appLockEnabled && !appUnlocked && !showSplash) {
                        triggerUnlock()
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    if (appLockEnabled && !appUnlocked && !showSplash) {
                        Surface(
                            modifier = Modifier.fillMaxSize(),
                            color = MaterialTheme.colorScheme.background
                        ) {
                            Column(
                                modifier = Modifier.fillMaxSize().padding(32.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    Icons.Rounded.Lock,
                                    contentDescription = null,
                                    tint = BrandTeal,
                                    modifier = Modifier.size(64.dp)
                                )
                                Spacer(Modifier.height(16.dp))
                                Text("UNI-Down is Locked", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    lockError ?: "Authenticate with biometrics or device credential to continue.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (lockError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(Modifier.height(24.dp))
                                Button(
                                    onClick = triggerUnlock,
                                    colors = ButtonDefaults.buttonColors(containerColor = BrandTeal),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.Rounded.Fingerprint, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Unlock")
                                }
                                if (prefs.hasVaultPin()) {
                                    Spacer(Modifier.height(8.dp))
                                    TextButton(onClick = {
                                        pinInput = ""
                                        pinError = null
                                        showPinFallbackDialog = true
                                    }) {
                                        Text("Use PIN Instead", color = BrandTeal)
                                    }
                                }
                            }
                        }
                    } else if (!onboardingDone && !showSplash) {
                        AppRundownOverlay(onFinish = {
                            prefs.setOnboardingDone(true)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        })
                    } else {
                        MainShell(
                            sharedUrl = incomingSharedUrl.value,
                            onClearSharedUrl = { incomingSharedUrl.value = null },
                            requestedTab = requestedTab.value,
                            onClearRequestedTab = { requestedTab.value = null }
                        )
                    }

                    if (showPinFallbackDialog) {
                        AlertDialog(
                            onDismissRequest = { showPinFallbackDialog = false },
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
                                        Text(pinError!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            },
                            confirmButton = {
                                Button(
                                    onClick = {
                                        if (prefs.verifyVaultPin(pinInput)) {
                                            showPinFallbackDialog = false
                                            appUnlocked = true
                                        } else {
                                            pinError = "Incorrect PIN"
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = BrandTeal)
                                ) {
                                    Text("Unlock")
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { showPinFallbackDialog = false }) { Text("Cancel") }
                            }
                        )
                    }

                    AnimatedVisibility(
                        visible = showSplash,
                        exit = fadeOut(tween(260, easing = FastOutSlowInEasing))
                    ) {
                        SplashOverlay(prefs.activeIconAlias.value)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!sharedText.isNullOrBlank()) {
                incomingSharedUrl.value = sharedText.trim()
            }
        }
        val tabName = intent?.getStringExtra(EXTRA_OPEN_TAB)
        if (!tabName.isNullOrBlank()) {
            requestedTab.value = runCatching { MainTab.valueOf(tabName) }.getOrNull()
        }
    }

    companion object {
        const val EXTRA_OPEN_TAB = "open_tab"
    }

    private fun applyLocale(lang: String) {
        val locale = Locale.forLanguageTag(lang)
        Locale.setDefault(locale)
        val config = Configuration(resources.configuration)
        config.setLocale(locale)
        @Suppress("DEPRECATION")
        resources.updateConfiguration(config, resources.displayMetrics)
    }
}

@Composable
private fun MainShell(
    sharedUrl: String?,
    onClearSharedUrl: () -> Unit,
    requestedTab: MainTab? = null,
    onClearRequestedTab: () -> Unit = {}
) {
    val prefs = UniDownApp.instance.prefs
    val allDownloads by remember { UniDownApp.instance.database.downloadDao().observeAll() }.collectAsState(initial = emptyList())
    val activeCount = remember(allDownloads) {
        allDownloads.count { it.status in setOf(DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING, DownloadStatus.MERGING) }
    }
    var currentTab by remember {
        mutableStateOf(
            runCatching { MainTab.valueOf(prefs.lastOpenedTab.value) }.getOrDefault(MainTab.SEARCH)
        )
    }

    LaunchedEffect(currentTab) {
        prefs.setLastOpenedTab(currentTab.name)
    }

    LaunchedEffect(sharedUrl) {
        if (!sharedUrl.isNullOrBlank()) currentTab = MainTab.SEARCH
    }
    LaunchedEffect(requestedTab) {
        if (requestedTab != null) {
            currentTab = requestedTab
            onClearRequestedTab()
        }
    }

    Scaffold(
        bottomBar = {
            Column {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                val items = listOf(
                    Triple(MainTab.SEARCH, R.string.nav_search, Icons.Rounded.Search),
                    Triple(MainTab.DOWNLOADS, R.string.nav_downloads, Icons.Rounded.Download),
                    Triple(MainTab.FOLDERS, R.string.nav_folders, Icons.Rounded.Folder),
                    Triple(MainTab.SETTINGS, R.string.nav_settings, Icons.Rounded.Settings)
                )
                items.forEach { (tab, labelRes, icon) ->
                    NavigationBarItem(
                        selected = currentTab == tab,
                        onClick = { currentTab = tab },
                        icon = {
                            if (tab == MainTab.DOWNLOADS && activeCount > 0) {
                                BadgedBox(
                                    badge = {
                                        Badge(
                                            containerColor = BrandTeal,
                                            contentColor = Color.White
                                        ) {
                                            Text(if (activeCount > 99) "99+" else "$activeCount")
                                        }
                                    }
                                ) {
                                    Icon(icon, contentDescription = stringResource(labelRes))
                                }
                            } else {
                                Icon(icon, contentDescription = stringResource(labelRes))
                            }
                        },
                        label = { Text(stringResource(labelRes)) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = BrandTeal,
                            selectedTextColor = BrandTeal,
                            indicatorColor = BrandTeal.copy(alpha = 0.16f)
                        )
                    )
                }
            }
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            AnimatedContent(
                targetState = currentTab,
                transitionSpec = {
                    val forward = targetState.ordinal >= initialState.ordinal
                    val enter = slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) {
                        if (forward) it / 16 else -it / 16
                    } + fadeIn(tween(220, easing = FastOutSlowInEasing))
                    val exit = slideOutHorizontally(tween(200, easing = FastOutSlowInEasing)) {
                        if (forward) -it / 16 else it / 16
                    } + fadeOut(tween(180, easing = FastOutSlowInEasing))
                    enter togetherWith exit
                },
                label = "main_tab_transition"
            ) { tab ->
                when (tab) {
                    MainTab.SEARCH -> SearchScreen(
                        sharedIncomingUrl = sharedUrl,
                        onClearSharedUrl = onClearSharedUrl,
                        onNavigateToDownloads = { currentTab = MainTab.DOWNLOADS }
                    )
                    MainTab.DOWNLOADS -> DownloadsScreen()
                    MainTab.FOLDERS -> FoldersScreen()
                    MainTab.SETTINGS -> SettingsScreen()
                }
            }
        }
    }
}

@Composable
private fun SplashOverlay(activeIconAlias: String = "UniDownIcon1") {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkBackground),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Image(
                painter = painterResource(LauncherIconHelper.resolveMipmapRes(activeIconAlias)),
                contentDescription = null,
                modifier = Modifier.size(116.dp)
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.app_name),
                color = Color.White,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

private data class RundownSlide(
    val titleRes: Int,
    val descRes: Int,
    val icon: androidx.compose.ui.graphics.vector.ImageVector?,
    val badges: List<String>
)

@Composable
private fun AppRundownOverlay(onFinish: () -> Unit) {
    var page by remember { mutableIntStateOf(0) }
    val slides = remember {
        listOf(
            RundownSlide(
                titleRes = R.string.rundown_title_1,
                descRes = R.string.rundown_desc_1,
                icon = null, // Uses UNI-Down badge icon
                badges = listOf("4-Chunk Parallel", "FFmpeg Studio", "Offline Vault")
            ),
            RundownSlide(
                titleRes = R.string.rundown_title_2,
                descRes = R.string.rundown_desc_2,
                icon = Icons.Rounded.CloudDownload,
                badges = listOf("YouTube 4K", "IG Stories & Reels", "Quick Share")
            ),
            RundownSlide(
                titleRes = R.string.rundown_title_3,
                descRes = R.string.rundown_desc_3,
                icon = Icons.Rounded.PlayCircle,
                badges = listOf("Media3 PiP", "PDF / Docs", "Video & Image Edit")
            ),
            RundownSlide(
                titleRes = R.string.rundown_title_4,
                descRes = R.string.rundown_desc_4,
                icon = Icons.Rounded.VerifiedUser,
                badges = listOf("AES-256 Keystore", "EXIF Strip", ".nomedia & FLAG_SECURE")
            )
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .systemBarsPadding()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${page + 1} / ${slides.size}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            TextButton(onClick = onFinish) {
                Text(stringResource(R.string.onboarding_skip), color = BrandTeal, fontWeight = FontWeight.SemiBold)
            }
        }

        AnimatedContent(
            targetState = page,
            transitionSpec = {
                val forward = targetState >= initialState
                (slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) { if (forward) it / 4 else -it / 4 } + fadeIn(tween(200))) togetherWith
                    (slideOutHorizontally(tween(200, easing = FastOutSlowInEasing)) { if (forward) -it / 4 else it / 4 } + fadeOut(tween(150)))
            },
            label = "rundown_slide"
        ) { currentPage ->
            val slide = slides[currentPage]
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    shadowElevation = 2.dp,
                    modifier = Modifier.size(120.dp)
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                        if (slide.icon == null) {
                            Image(
                                painter = painterResource(R.drawable.ic_unidown_badge),
                                contentDescription = null,
                                modifier = Modifier.size(84.dp)
                            )
                        } else {
                            Icon(
                                slide.icon,
                                contentDescription = null,
                                tint = BrandTeal,
                                modifier = Modifier.size(64.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(28.dp))

                Text(
                    text = stringResource(slide.titleRes),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onBackground
                )

                Spacer(Modifier.height(14.dp))

                Text(
                    text = stringResource(slide.descRes),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(Modifier.height(22.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    slide.badges.forEach { badge ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = BrandTeal.copy(alpha = 0.14f),
                            border = androidx.compose.foundation.BorderStroke(1.dp, BrandTeal.copy(alpha = 0.35f))
                        ) {
                            Text(
                                text = badge,
                                color = BrandTeal,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                slides.indices.forEach { idx ->
                    val dotWidth by animateDpAsState(
                        targetValue = if (idx == page) 24.dp else 8.dp,
                        animationSpec = tween(220),
                        label = "dot_w"
                    )
                    Box(
                        modifier = Modifier
                            .height(8.dp)
                            .width(dotWidth)
                            .background(
                                color = if (idx == page) BrandTeal else MaterialTheme.colorScheme.outline,
                                shape = CircleShape
                            )
                    )
                }
            }

            Spacer(Modifier.height(20.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (page > 0) {
                    OutlinedButton(
                        onClick = { page-- },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                    ) {
                        Text(stringResource(R.string.rundown_back))
                    }
                }
                Button(
                    onClick = {
                        if (page < slides.lastIndex) page++ else onFinish()
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = BrandTeal),
                    modifier = Modifier
                        .weight(if (page > 0) 1.6f else 1f)
                        .height(52.dp)
                ) {
                    Text(
                        text = stringResource(if (page < slides.lastIndex) R.string.onboarding_next else R.string.onboarding_start),
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
