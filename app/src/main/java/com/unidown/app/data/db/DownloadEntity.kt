package com.unidown.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    MERGING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED
}

@Entity(tableName = "downloads")
data class DownloadEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val groupId: Int,
    val title: String,
    val fileName: String,
    val sourceUrl: String,
    val site: String,
    val quality: String,
    val extension: String,
    val thumbnailUrl: String?,
    val targetDir: String,
    val outputFilePath: String,
    val urlsJson: String,
    val commandsJson: String?,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val speedBytesPerSec: Long = 0L,
    val etaMillis: Long = -1L,
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val priorityOrder: Long = System.currentTimeMillis(),
    val subtitleUrl: String? = null,
    val subtitleLang: String? = null,
    val saveToVault: Boolean = false,
    val convertToMp3: Boolean = false,
    val artist: String? = null,
    val clipStartSec: Double? = null,
    val clipEndSec: Double? = null
)
