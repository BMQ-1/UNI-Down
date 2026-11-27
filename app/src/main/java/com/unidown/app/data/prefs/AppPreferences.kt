package com.unidown.app.data.prefs

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class DownloadPathMode(val value: Int) {
    BY_MY_FILES(0),
    BY_SOURCE(1),
    BY_TYPE(2),
    BY_ASKING_ME(3);

    companion object {
        fun fromInt(v: Int) = entries.firstOrNull { it.value == v } ?: BY_MY_FILES
    }
}

enum class SortBy(val key: String) {
    DATE("DATE"),
    NAME("NAME"),
    SIZE("SIZE"),
    KIND("BY_KIND");

    companion object {
        fun fromKey(k: String) = entries.firstOrNull { it.key == k } ?: DATE
    }
}

class AppPreferences(context: Context) {
    private val sp: SharedPreferences =
        context.getSharedPreferences("unidown_prefs", Context.MODE_PRIVATE)

    private val _themeMode = MutableStateFlow(sp.getInt("app_theme_mode", 1))
    val themeMode: StateFlow<Int> = _themeMode.asStateFlow()

    private val defaultLang = if (java.util.Locale.getDefault().language.equals("ar", ignoreCase = true)) "ar" else "en"
    private val _language = MutableStateFlow(sp.getString("app_language", defaultLang) ?: defaultLang)
    val language: StateFlow<String> = _language.asStateFlow()

    private val _downloadPathMode = MutableStateFlow(
        DownloadPathMode.fromInt(sp.getInt("default_download_path", DownloadPathMode.BY_MY_FILES.value))
    )
    val downloadPathMode: StateFlow<DownloadPathMode> = _downloadPathMode.asStateFlow()

    private val _autoSaveGallery = MutableStateFlow(sp.getBoolean("auto_save_to_gallery", true))
    val autoSaveGallery: StateFlow<Boolean> = _autoSaveGallery.asStateFlow()

    private val _parallelConnections = MutableStateFlow(sp.getInt("parallel_connections", 6).coerceIn(2, 8))
    val parallelConnections: StateFlow<Int> = _parallelConnections.asStateFlow()

    private val _maxConcurrentDownloads = MutableStateFlow(sp.getInt("max_concurrent_downloads", 2).coerceIn(1, 4))
    val maxConcurrentDownloads: StateFlow<Int> = _maxConcurrentDownloads.asStateFlow()

    private val _preferredQuality = MutableStateFlow(sp.getString("preferred_quality", "BEST") ?: "BEST")
    val preferredQuality: StateFlow<String> = _preferredQuality.asStateFlow()

    private val _publicFolderName = MutableStateFlow(sp.getString("public_folder_name", "UNI-Down") ?: "UNI-Down")
    val publicFolderName: StateFlow<String> = _publicFolderName.asStateFlow()

    private val _wifiOnlyDownloads = MutableStateFlow(sp.getBoolean("wifi_only_downloads", false))
    val wifiOnlyDownloads: StateFlow<Boolean> = _wifiOnlyDownloads.asStateFlow()

    private val _autoDeleteCompleted = MutableStateFlow(sp.getBoolean("auto_delete_completed", false))
    val autoDeleteCompleted: StateFlow<Boolean> = _autoDeleteCompleted.asStateFlow()

    private val _hideExtensions = MutableStateFlow(sp.getBoolean("hide_file_extensions", false))
    val hideExtensions: StateFlow<Boolean> = _hideExtensions.asStateFlow()

    private val _sortBy = MutableStateFlow(SortBy.fromKey(sp.getString("sort_by", "DATE") ?: "DATE"))
    val sortBy: StateFlow<SortBy> = _sortBy.asStateFlow()

    private val _isGridView = MutableStateFlow(sp.getBoolean("files_grid_view", false))
    val isGridView: StateFlow<Boolean> = _isGridView.asStateFlow()

    private val _skipSeconds = MutableStateFlow(sp.getInt("player_skip_seconds", 10))
    val skipSeconds: StateFlow<Int> = _skipSeconds.asStateFlow()

    private val _pipEnabled = MutableStateFlow(sp.getBoolean("pip_mode", true))
    val pipEnabled: StateFlow<Boolean> = _pipEnabled.asStateFlow()

    private val _gesturesEnabled = MutableStateFlow(sp.getBoolean("gestures_enabled", true))
    val gesturesEnabled: StateFlow<Boolean> = _gesturesEnabled.asStateFlow()

    private val _customExtractorUrl = MutableStateFlow(sp.getString("custom_extractor_url", "") ?: "")
    val customExtractorUrl: StateFlow<String> = _customExtractorUrl.asStateFlow()

    private val _customSpleeterUrl = MutableStateFlow(sp.getString("custom_spleeter_url", "") ?: "")
    val customSpleeterUrl: StateFlow<String> = _customSpleeterUrl.asStateFlow()

    private val _activeIconAlias = MutableStateFlow(sp.getString("active_icon_alias", "UniDownIcon1") ?: "UniDownIcon1")
    val activeIconAlias: StateFlow<String> = _activeIconAlias.asStateFlow()

    private val _onboardingDone = MutableStateFlow(sp.getBoolean("onboarding_done", false))
    val onboardingDone: StateFlow<Boolean> = _onboardingDone.asStateFlow()

    private val _pinnedPaths = MutableStateFlow(sp.getStringSet("pinned_files", emptySet()) ?: emptySet())
    val pinnedPaths: StateFlow<Set<String>> = _pinnedPaths.asStateFlow()

    private val _screenPrivacyEnabled = MutableStateFlow(sp.getBoolean("screen_privacy_secure", false))
    val screenPrivacyEnabled: StateFlow<Boolean> = _screenPrivacyEnabled.asStateFlow()

    private val _stripExifEnabled = MutableStateFlow(sp.getBoolean("strip_exif_metadata", true))
    val stripExifEnabled: StateFlow<Boolean> = _stripExifEnabled.asStateFlow()

    private val _hideFromGallery = MutableStateFlow(sp.getBoolean("hide_from_gallery_nomedia", false))
    val hideFromGallery: StateFlow<Boolean> = _hideFromGallery.asStateFlow()

    private val _vaultLockEnabled = MutableStateFlow(sp.getBoolean("vault_lock_enabled", false))
    val vaultLockEnabled: StateFlow<Boolean> = _vaultLockEnabled.asStateFlow()

    private val _appLockEnabled = MutableStateFlow(sp.getBoolean("app_lock_enabled", false))
    val appLockEnabled: StateFlow<Boolean> = _appLockEnabled.asStateFlow()

    private val _vaultPinHash = MutableStateFlow(sp.getString("vault_pin_hash", "") ?: "")
    val vaultPinHash: StateFlow<String> = _vaultPinHash.asStateFlow()

    private val _vaultEncryptFiles = MutableStateFlow(sp.getBoolean("vault_encrypt_files", true))
    val vaultEncryptFiles: StateFlow<Boolean> = _vaultEncryptFiles.asStateFlow()

    private val _autoDownloadSubtitles = MutableStateFlow(sp.getBoolean("auto_download_subtitles", false))
    val autoDownloadSubtitles: StateFlow<Boolean> = _autoDownloadSubtitles.asStateFlow()

    private val _preferredSubtitleLang = MutableStateFlow(sp.getString("preferred_subtitle_lang", "en") ?: "en")
    val preferredSubtitleLang: StateFlow<String> = _preferredSubtitleLang.asStateFlow()

    private val _embedMetadata = MutableStateFlow(sp.getBoolean("embed_metadata", true))
    val embedMetadata: StateFlow<Boolean> = _embedMetadata.asStateFlow()

    private val _clipboardPromptEnabled = MutableStateFlow(sp.getBoolean("clipboard_prompt_enabled", false))
    val clipboardPromptEnabled: StateFlow<Boolean> = _clipboardPromptEnabled.asStateFlow()

    private val _searchHistoryEnabled = MutableStateFlow(sp.getBoolean("search_history_enabled", true))
    val searchHistoryEnabled: StateFlow<Boolean> = _searchHistoryEnabled.asStateFlow()

    private val _sponsorBlockEnabled = MutableStateFlow(sp.getBoolean("sponsorblock_enabled", false))
    val sponsorBlockEnabled: StateFlow<Boolean> = _sponsorBlockEnabled.asStateFlow()

    private val _preferredVideoCodec = MutableStateFlow(sp.getString("preferred_video_codec", "COMPAT") ?: "COMPAT")
    val preferredVideoCodec: StateFlow<String> = _preferredVideoCodec.asStateFlow()

    private val _customSafTreeUri = MutableStateFlow(sp.getString("custom_saf_tree_uri", "") ?: "")
    val customSafTreeUri: StateFlow<String> = _customSafTreeUri.asStateFlow()

    private val _speedLimitKbps = MutableStateFlow(sp.getInt("speed_limit_kbps", 0))
    val speedLimitKbps: StateFlow<Int> = _speedLimitKbps.asStateFlow()

    private val _filenameTemplate = MutableStateFlow(sp.getString("filename_template", "{title} ({quality})") ?: "{title} ({quality})")
    val filenameTemplate: StateFlow<String> = _filenameTemplate.asStateFlow()

    private val _autoUpdateYtDlp = MutableStateFlow(sp.getBoolean("auto_update_ytdlp", false))
    val autoUpdateYtDlp: StateFlow<Boolean> = _autoUpdateYtDlp.asStateFlow()

    private val _scheduleWindowEnabled = MutableStateFlow(sp.getBoolean("schedule_window_enabled", false))
    val scheduleWindowEnabled: StateFlow<Boolean> = _scheduleWindowEnabled.asStateFlow()

    private val _scheduleStartHour = MutableStateFlow(sp.getInt("schedule_start_hour", 1).coerceIn(0, 23))
    val scheduleStartHour: StateFlow<Int> = _scheduleStartHour.asStateFlow()

    private val _scheduleEndHour = MutableStateFlow(sp.getInt("schedule_end_hour", 6).coerceIn(0, 23))
    val scheduleEndHour: StateFlow<Int> = _scheduleEndHour.asStateFlow()

    private val _splitChaptersEnabled = MutableStateFlow(sp.getBoolean("split_chapters_enabled", false))
    val splitChaptersEnabled: StateFlow<Boolean> = _splitChaptersEnabled.asStateFlow()

    private val _lastOpenedTab = MutableStateFlow(sp.getString("last_opened_tab", "SEARCH") ?: "SEARCH")
    val lastOpenedTab: StateFlow<String> = _lastOpenedTab.asStateFlow()

    private val _searchHistory = MutableStateFlow(loadSearchHistory())
    val searchHistory: StateFlow<List<String>> = _searchHistory.asStateFlow()

    private fun loadSearchHistory(): List<String> {
        val raw = sp.getString("search_history_list", "") ?: ""
        return raw.split("\n").map { it.trim() }.filter { it.isNotBlank() }
    }

    fun setThemeMode(mode: Int) {
        sp.edit().putInt("app_theme_mode", mode).apply()
        _themeMode.value = mode
    }

    fun setLanguage(lang: String) {
        sp.edit().putString("app_language", lang).apply()
        _language.value = lang
    }

    fun setDownloadPathMode(mode: DownloadPathMode) {
        sp.edit().putInt("default_download_path", mode.value).apply()
        _downloadPathMode.value = mode
    }

    fun setAutoSaveGallery(enabled: Boolean) {
        sp.edit().putBoolean("auto_save_to_gallery", enabled).apply()
        _autoSaveGallery.value = enabled
    }

    fun setAutoDeleteCompleted(enabled: Boolean) {
        sp.edit().putBoolean("auto_delete_completed", enabled).apply()
        _autoDeleteCompleted.value = enabled
    }

    fun setHideExtensions(enabled: Boolean) {
        sp.edit().putBoolean("hide_file_extensions", enabled).apply()
        _hideExtensions.value = enabled
    }

    fun setSortBy(sort: SortBy) {
        sp.edit().putString("sort_by", sort.key).apply()
        _sortBy.value = sort
    }

    fun setGridView(grid: Boolean) {
        sp.edit().putBoolean("files_grid_view", grid).apply()
        _isGridView.value = grid
    }

    fun setSkipSeconds(sec: Int) {
        sp.edit().putInt("player_skip_seconds", sec).apply()
        _skipSeconds.value = sec
    }

    fun setPipEnabled(enabled: Boolean) {
        sp.edit().putBoolean("pip_mode", enabled).apply()
        _pipEnabled.value = enabled
    }

    fun setGesturesEnabled(enabled: Boolean) {
        sp.edit().putBoolean("gestures_enabled", enabled).apply()
        _gesturesEnabled.value = enabled
    }

    fun setCustomExtractorUrl(url: String) {
        sp.edit().putString("custom_extractor_url", url.trim()).apply()
        _customExtractorUrl.value = url.trim()
    }

    fun setCustomSpleeterUrl(url: String) {
        sp.edit().putString("custom_spleeter_url", url.trim()).apply()
        _customSpleeterUrl.value = url.trim()
    }

    fun setActiveIconAlias(alias: String) {
        sp.edit().putString("active_icon_alias", alias).apply()
        _activeIconAlias.value = alias
    }

    fun setOnboardingDone(done: Boolean) {
        sp.edit().putBoolean("onboarding_done", done).apply()
        _onboardingDone.value = done
    }

    fun togglePin(path: String) {
        val next = _pinnedPaths.value.toMutableSet()
        if (!next.add(path)) next.remove(path)
        sp.edit().putStringSet("pinned_files", next).apply()
        _pinnedPaths.value = next
    }

    fun setScreenPrivacyEnabled(enabled: Boolean) {
        sp.edit().putBoolean("screen_privacy_secure", enabled).apply()
        _screenPrivacyEnabled.value = enabled
    }

    fun setStripExifEnabled(enabled: Boolean) {
        sp.edit().putBoolean("strip_exif_metadata", enabled).apply()
        _stripExifEnabled.value = enabled
    }

    fun setHideFromGallery(enabled: Boolean) {
        sp.edit().putBoolean("hide_from_gallery_nomedia", enabled).apply()
        _hideFromGallery.value = enabled
    }

    fun setParallelConnections(count: Int) {
        val clamped = count.coerceIn(2, 8)
        sp.edit().putInt("parallel_connections", clamped).apply()
        _parallelConnections.value = clamped
    }

    fun setMaxConcurrentDownloads(count: Int) {
        val clamped = count.coerceIn(1, 4)
        sp.edit().putInt("max_concurrent_downloads", clamped).apply()
        _maxConcurrentDownloads.value = clamped
    }

    fun setPreferredQuality(quality: String) {
        sp.edit().putString("preferred_quality", quality).apply()
        _preferredQuality.value = quality
    }

    fun setPublicFolderName(name: String) {
        val clean = name.replace(Regex("[\\\\/:*?\"<>|\\n\\r]+"), "_").trim().ifBlank { "UNI-Down" }
        sp.edit().putString("public_folder_name", clean).apply()
        _publicFolderName.value = clean
    }

    fun setWifiOnlyDownloads(enabled: Boolean) {
        sp.edit().putBoolean("wifi_only_downloads", enabled).apply()
        _wifiOnlyDownloads.value = enabled
    }

    fun setVaultLockEnabled(enabled: Boolean) {
        sp.edit().putBoolean("vault_lock_enabled", enabled).apply()
        _vaultLockEnabled.value = enabled
    }

    fun setAppLockEnabled(enabled: Boolean) {
        sp.edit().putBoolean("app_lock_enabled", enabled).apply()
        _appLockEnabled.value = enabled
    }

    fun setVaultEncryptFiles(enabled: Boolean) {
        sp.edit().putBoolean("vault_encrypt_files", enabled).apply()
        _vaultEncryptFiles.value = enabled
    }

    fun setAutoDownloadSubtitles(enabled: Boolean) {
        sp.edit().putBoolean("auto_download_subtitles", enabled).apply()
        _autoDownloadSubtitles.value = enabled
    }

    fun setPreferredSubtitleLang(lang: String) {
        sp.edit().putString("preferred_subtitle_lang", lang).apply()
        _preferredSubtitleLang.value = lang
    }

    fun setEmbedMetadata(enabled: Boolean) {
        sp.edit().putBoolean("embed_metadata", enabled).apply()
        _embedMetadata.value = enabled
    }

    fun setClipboardPromptEnabled(enabled: Boolean) {
        sp.edit().putBoolean("clipboard_prompt_enabled", enabled).apply()
        _clipboardPromptEnabled.value = enabled
    }

    fun setSearchHistoryEnabled(enabled: Boolean) {
        sp.edit().putBoolean("search_history_enabled", enabled).apply()
        _searchHistoryEnabled.value = enabled
    }

    fun setSponsorBlockEnabled(enabled: Boolean) {
        sp.edit().putBoolean("sponsorblock_enabled", enabled).apply()
        _sponsorBlockEnabled.value = enabled
    }

    fun setPreferredVideoCodec(codec: String) {
        sp.edit().putString("preferred_video_codec", codec).apply()
        _preferredVideoCodec.value = codec
    }

    fun setCustomSafTreeUri(uri: String) {
        sp.edit().putString("custom_saf_tree_uri", uri).apply()
        _customSafTreeUri.value = uri
    }

    fun setSpeedLimitKbps(kbps: Int) {
        val clean = kbps.coerceAtLeast(0)
        sp.edit().putInt("speed_limit_kbps", clean).apply()
        _speedLimitKbps.value = clean
    }

    fun setFilenameTemplate(template: String) {
        val clean = template.trim().ifBlank { "{title} ({quality})" }
        sp.edit().putString("filename_template", clean).apply()
        _filenameTemplate.value = clean
    }

    fun setAutoUpdateYtDlp(enabled: Boolean) {
        sp.edit().putBoolean("auto_update_ytdlp", enabled).apply()
        _autoUpdateYtDlp.value = enabled
    }

    fun setScheduleWindowEnabled(enabled: Boolean) {
        sp.edit().putBoolean("schedule_window_enabled", enabled).apply()
        _scheduleWindowEnabled.value = enabled
    }

    fun setScheduleHours(startHour: Int, endHour: Int) {
        val s = startHour.coerceIn(0, 23)
        val e = endHour.coerceIn(0, 23)
        sp.edit().putInt("schedule_start_hour", s).putInt("schedule_end_hour", e).apply()
        _scheduleStartHour.value = s
        _scheduleEndHour.value = e
    }

    fun setSplitChaptersEnabled(enabled: Boolean) {
        sp.edit().putBoolean("split_chapters_enabled", enabled).apply()
        _splitChaptersEnabled.value = enabled
    }

    fun setLastOpenedTab(tabName: String) {
        sp.edit().putString("last_opened_tab", tabName).apply()
        _lastOpenedTab.value = tabName
    }

    fun addSearchHistory(url: String) {
        if (!_searchHistoryEnabled.value || _screenPrivacyEnabled.value) return
        val clean = url.trim()
        if (clean.isBlank()) return
        val next = (listOf(clean) + _searchHistory.value.filter { it != clean }).take(12)
        sp.edit().putString("search_history_list", next.joinToString("\n")).apply()
        _searchHistory.value = next
    }

    fun clearSearchHistory() {
        sp.edit().remove("search_history_list").apply()
        _searchHistory.value = emptyList()
    }

    fun setVaultPin(pin: String) {
        val hash = if (pin.isBlank()) "" else hashPin(pin)
        sp.edit().putString("vault_pin_hash", hash).apply()
        _vaultPinHash.value = hash
    }

    fun hasVaultPin(): Boolean = _vaultPinHash.value.isNotBlank()

    fun verifyVaultPin(pin: String): Boolean {
        val stored = _vaultPinHash.value
        if (stored.isBlank()) return false
        val expected = if (stored.startsWith("pbkdf2:")) hashPinPbkdf2(pin) else hashPinLegacySha256(pin)
        return java.security.MessageDigest.isEqual(
            stored.toByteArray(Charsets.UTF_8),
            expected.toByteArray(Charsets.UTF_8)
        )
    }

    private fun hashPin(pin: String): String = hashPinPbkdf2(pin)

    private fun getOrCreatePinSalt(): String =
        sp.getString("vault_pin_salt", null) ?: run {
            val generated = java.util.UUID.randomUUID().toString()
            sp.edit().putString("vault_pin_salt", generated).apply()
            generated
        }

    private fun hashPinPbkdf2(pin: String): String {
        val salt = getOrCreatePinSalt()
        val spec = javax.crypto.spec.PBEKeySpec(pin.toCharArray(), salt.toByteArray(Charsets.UTF_8), 65_536, 256)
        val key = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return "pbkdf2:" + key.joinToString("") { "%02x".format(it) }
    }

    private fun hashPinLegacySha256(pin: String): String {
        val salt = getOrCreatePinSalt()
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest("$salt:$pin".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
