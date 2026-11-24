package com.unidown.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY priorityOrder DESC, createdAt DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE id = :id")
    suspend fun getById(id: Long): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE status IN ('QUEUED', 'DOWNLOADING', 'MERGING')")
    suspend fun getActive(): List<DownloadEntity>

    @Query("SELECT * FROM downloads WHERE status = 'PAUSED'")
    suspend fun getPaused(): List<DownloadEntity>

    @Query("SELECT * FROM downloads WHERE status = 'QUEUED' ORDER BY priorityOrder DESC, createdAt ASC LIMIT 1")
    suspend fun getNextQueued(): DownloadEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: DownloadEntity): Long

    @Update
    suspend fun update(entity: DownloadEntity)

    @Query("UPDATE downloads SET status = :status, errorMessage = :error WHERE id = :id")
    suspend fun updateStatus(id: Long, status: DownloadStatus, error: String? = null)

    @Query("UPDATE downloads SET priorityOrder = :newPriority WHERE id = :id")
    suspend fun bumpPriority(id: Long, newPriority: Long)

    @Query("UPDATE downloads SET status = 'PAUSED', errorMessage = 'Interrupted — tap Resume to continue' WHERE status IN ('DOWNLOADING', 'MERGING')")
    suspend fun resetOrphanedActiveToPaused()

    @Query("UPDATE downloads SET status = 'QUEUED', errorMessage = NULL WHERE status = 'PAUSED' AND (errorMessage LIKE 'Waiting for Wi-Fi%' OR errorMessage LIKE 'Scheduled for%')")
    suspend fun requeueWifiWaiting(): Int

    @Query("UPDATE downloads SET downloadedBytes = :downloaded, totalBytes = :total, speedBytesPerSec = :speed, etaMillis = :eta WHERE id = :id")
    suspend fun updateProgress(id: Long, downloaded: Long, total: Long, speed: Long, eta: Long)

    @Query("UPDATE downloads SET status = :status, outputFilePath = :path, downloadedBytes = :size, totalBytes = :size, speedBytesPerSec = 0, etaMillis = 0 WHERE id = :id")
    suspend fun markCompleted(id: Long, status: DownloadStatus, path: String, size: Long)

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM downloads WHERE status = 'COMPLETED'")
    suspend fun deleteCompleted()
}
