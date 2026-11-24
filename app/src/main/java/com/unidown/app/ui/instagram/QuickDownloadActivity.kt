package com.unidown.app.ui.instagram

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.unidown.app.engine.downloader.DownloadService

/**
 * Instant background share-sheet target modeled on InstaDownload's `QuickDownloadActivity`.
 * Sharing any Instagram / TikTok / YouTube / media URL here extracts & downloads in the background.
 */
class QuickDownloadActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raw = intent?.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim()
        val extractedUrl = raw?.let {
            val found = Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE).find(it)?.value ?: it
            com.unidown.app.engine.extractor.UrlSanitizer.cleanUrl(found)
        }
        if (!extractedUrl.isNullOrBlank()) {
            DownloadService.enqueueQuickUrl(applicationContext, extractedUrl)
            Toast.makeText(applicationContext, "UNI-Down: Quick download started", Toast.LENGTH_SHORT).show()
        }
        finish()
    }
}
