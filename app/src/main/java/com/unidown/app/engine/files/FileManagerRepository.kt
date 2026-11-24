package com.unidown.app.engine.files

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import com.unidown.app.data.model.DuplicateGroup
import com.unidown.app.data.model.FileCategory
import com.unidown.app.data.model.FileItem
import com.unidown.app.data.prefs.SortBy
import com.unidown.app.engine.security.SecurityPrivacyHelper
import com.unidown.app.engine.security.VaultCryptoHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class FileManagerRepository(private val context: Context) {

    val rootDir: File
        get() = File(context.getExternalFilesDir(null), "UniDownFiles").apply { mkdirs() }

    val trashDir: File
        get() = File(context.getExternalFilesDir(null), ".UniDownTrash").apply { mkdirs() }

    val vaultDir: File
        get() = File(context.getExternalFilesDir(null), ".UniDownVault").apply {
            mkdirs()
            val nomedia = File(this, ".nomedia")
            if (!nomedia.exists()) runCatching { nomedia.createNewFile() }
        }

    companion object {
        val VIDEO_EXTS = setOf("mp4", "mkv", "webm", "mov", "avi", "flv", "3gp", "ts", "m4v")
        val AUDIO_EXTS = setOf("mp3", "m4a", "wav", "aac", "ogg", "flac", "opus", "wma")
        val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "bmp", "heic", "gif")
        val DOC_EXTS = setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "json", "csv", "xml", "srt", "vtt", "svg", "ttf", "otf", "woff")
        val ARCHIVE_EXTS = setOf("zip", "rar", "7z", "tar", "gz")
    }

    suspend fun listFiles(
        category: FileCategory,
        currentDir: File,
        sortBy: SortBy,
        pinnedPaths: Set<String>,
        query: String = ""
    ): List<FileItem> = withContext(Dispatchers.IO) {
        val rawFiles: List<File> = when (category) {
            FileCategory.FOLDERS -> currentDir.listFiles()?.toList().orEmpty()
            FileCategory.VAULT -> vaultDir.listFiles()?.toList().orEmpty()
            FileCategory.TRASH -> trashDir.listFiles()?.toList().orEmpty()
            FileCategory.VIDEOS -> collectAllFiles(rootDir).filter { it.extension.lowercase() in VIDEO_EXTS }
            FileCategory.AUDIO -> collectAllFiles(rootDir).filter { it.extension.lowercase() in AUDIO_EXTS }
            FileCategory.IMAGES -> collectAllFiles(rootDir).filter { it.extension.lowercase() in IMAGE_EXTS }
            FileCategory.DOCUMENTS -> collectAllFiles(rootDir).filter { it.extension.lowercase() in DOC_EXTS }
            FileCategory.ARCHIVES -> collectAllFiles(rootDir).filter { it.extension.lowercase() in ARCHIVE_EXTS }
        }

        val mapped = rawFiles
            .filter { !it.name.startsWith(".") }
            .filter { query.isBlank() || it.name.contains(query, ignoreCase = true) }
            .map { file ->
                FileItem(
                    file = file,
                    name = file.name,
                    path = file.absolutePath,
                    isDirectory = file.isDirectory,
                    sizeBytes = if (file.isDirectory) 0L else file.length(),
                    lastModified = file.lastModified(),
                    extension = file.extension.lowercase(),
                    isPinned = pinnedPaths.contains(file.absolutePath),
                    childCount = if (file.isDirectory) file.listFiles()?.size ?: 0 else 0
                )
            }

        val comparator = when (sortBy) {
            SortBy.DATE -> compareByDescending<FileItem> { it.isPinned }.thenByDescending { it.isDirectory }.thenByDescending { it.lastModified }
            SortBy.NAME -> compareByDescending<FileItem> { it.isPinned }.thenByDescending { it.isDirectory }.thenBy { it.name.lowercase() }
            SortBy.SIZE -> compareByDescending<FileItem> { it.isPinned }.thenByDescending { it.isDirectory }.thenByDescending { it.sizeBytes }
            SortBy.KIND -> compareByDescending<FileItem> { it.isPinned }.thenByDescending { it.isDirectory }.thenBy { it.extension }
        }
        mapped.sortedWith(comparator)
    }

    private fun collectAllFiles(dir: File): List<File> {
        val out = mutableListOf<File>()
        dir.listFiles()?.forEach { f ->
            if (f.isDirectory) out.addAll(collectAllFiles(f)) else out.add(f)
        }
        return out
    }

    fun createFolder(parent: File, name: String): Boolean {
        val safeName = SecurityPrivacyHelper.isValidSingleSegmentName(name) ?: return false
        val target = File(parent, safeName)
        if (!SecurityPrivacyHelper.isInsideDirectory(target, parent)) return false
        return !target.exists() && target.mkdirs()
    }

    fun renameFile(file: File, newName: String): Boolean {
        val parent = file.parentFile ?: return false
        val safeName = SecurityPrivacyHelper.isValidSingleSegmentName(newName) ?: return false
        val target = File(parent, safeName)
        if (!SecurityPrivacyHelper.isInsideDirectory(target, parent)) return false
        return !target.exists() && file.renameTo(target)
    }

    fun moveToTrash(file: File): Boolean {
        val dest = File(trashDir, "${System.currentTimeMillis()}__${file.name}")
        return file.renameTo(dest)
    }

    fun restoreFromTrash(file: File): Boolean {
        val originalName = file.name.substringAfter("__", file.name)
        val dest = uniqueDestFile(rootDir, originalName)
        return file.renameTo(dest)
    }

    fun deletePermanently(file: File): Boolean =
        if (file.isDirectory) file.deleteRecursively() else file.delete()

    fun emptyTrash(): Boolean =
        trashDir.listFiles()?.all { deletePermanently(it) } ?: true

    fun uniqueDestFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var idx = 1
        while (candidate.exists()) {
            candidate = File(dir, "${base}_($idx)$ext")
            idx++
        }
        return candidate
    }

    suspend fun exportVaultBackupZip(outputZip: File): Result<File> = withContext(Dispatchers.IO) {
        val tempDir = File(context.cacheDir, "vault_backup_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val exportItems = mutableListOf<File>()
            vaultDir.listFiles()?.filter { !it.name.startsWith(".") }?.forEach { item ->
                if (!item.isDirectory && VaultCryptoHelper.isEncryptedVaultFile(item)) {
                    exportItems.add(VaultCryptoHelper.decryptFile(item, tempDir, deleteSource = false))
                } else {
                    exportItems.add(item)
                }
            }
            if (exportItems.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("Private Vault is empty"))
            }
            compressToZip(exportItems, outputZip)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    fun purgeExpiredTrash(maxAgeDays: Int = 30): Int {
        val cutoff = System.currentTimeMillis() - maxAgeDays * 86_400_000L
        var removed = 0
        trashDir.listFiles()?.forEach { f ->
            val ts = f.name.substringBefore("__", "").toLongOrNull() ?: f.lastModified()
            if (ts < cutoff && deletePermanently(f)) removed++
        }
        return removed
    }

    data class StorageStats(
        val myFilesBytes: Long,
        val vaultBytes: Long,
        val trashBytes: Long,
        val tempCacheBytes: Long
    )

    fun computeStorageStats(): StorageStats {
        fun dirSize(dir: File?): Long {
            if (dir == null || !dir.exists()) return 0L
            return if (dir.isDirectory) dir.listFiles()?.sumOf { dirSize(it) } ?: 0L else dir.length()
        }
        val tmpDl = context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS)
            ?.listFiles()
            ?.filter { it.isDirectory && (it.name.startsWith("tmp_") || it.name.startsWith("tmp_hls_")) }
            ?.sumOf { dirSize(it) } ?: 0L
        val cacheBytes = dirSize(context.cacheDir) + dirSize(context.externalCacheDir) + tmpDl
        return StorageStats(
            myFilesBytes = dirSize(rootDir),
            vaultBytes = dirSize(vaultDir),
            trashBytes = dirSize(trashDir),
            tempCacheBytes = cacheBytes
        )
    }

    fun copyOrMove(file: File, targetDir: File, isMove: Boolean): Boolean {
        targetDir.mkdirs()
        val dest = uniqueDestFile(targetDir, file.name)
        return if (isMove) {
            if (file.renameTo(dest)) true
            else if (file.copyRecursively(dest, overwrite = false)) {
                if (file.isDirectory) file.deleteRecursively() else file.delete()
                true
            } else false
        } else {
            file.copyRecursively(dest, overwrite = false)
        }
    }

    suspend fun compressToZip(files: List<File>, outputZip: File): Result<File> = withContext(Dispatchers.IO) {
        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(outputZip))).use { zos ->
                files.forEach { file ->
                    addFileToZip(zos, file, "")
                }
            }
            Result.success(outputZip)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun addFileToZip(zos: ZipOutputStream, file: File, parentPath: String) {
        val entryName = if (parentPath.isEmpty()) file.name else "$parentPath/${file.name}"
        if (file.isDirectory) {
            file.listFiles()?.forEach { addFileToZip(zos, it, entryName) }
        } else {
            FileInputStream(file).use { fis ->
                zos.putNextEntry(ZipEntry(entryName))
                fis.copyTo(zos, 8192)
                zos.closeEntry()
            }
        }
    }

    suspend fun extractZip(zipFile: File, destDir: File): Result<File> = withContext(Dispatchers.IO) {
        try {
            destDir.mkdirs()
            ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val outFile = File(destDir, entry.name)
                    if (!SecurityPrivacyHelper.isInsideDirectory(outFile, destDir)) {
                        throw SecurityException("Zip slip detected: ${entry.name}")
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos -> zis.copyTo(fos, 8192) }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            Result.success(destDir)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    /**
     * Clean-room Kotlin replacement for `libduphunter_ffi.so`:
     * groups files by exact byte length first, then verifies SHA-256 hash.
     */
    suspend fun scanDuplicates(): List<DuplicateGroup> = withContext(Dispatchers.IO) {
        val all = collectAllFiles(rootDir).filter { it.length() > 0 }
        val bySize = all.groupBy { it.length() }.filterValues { it.size > 1 }
        val byHash = mutableMapOf<String, MutableList<FileItem>>()
        bySize.values.flatten().forEach { f ->
            val sha = sha256(f)
            byHash.getOrPut(sha) { mutableListOf() }.add(
                FileItem(f, f.name, f.absolutePath, false, f.length(), f.lastModified(), f.extension.lowercase())
            )
        }
        byHash.filterValues { it.size > 1 }.map { (hash, list) ->
            DuplicateGroup(hash, list.first().sizeBytes, list)
        }.sortedByDescending { it.sizeBytes * it.files.size }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { fis ->
            val buf = ByteArray(16 * 1024)
            var read = fis.read(buf)
            while (read != -1) {
                digest.update(buf, 0, read)
                read = fis.read(buf)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun createMediaRecorder(outputFile: File): MediaRecorder {
        val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
        recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        recorder.setAudioEncodingBitRate(128_000)
        recorder.setAudioSamplingRate(44_100)
        recorder.setOutputFile(outputFile.absolutePath)
        recorder.prepare()
        return recorder
    }
}
