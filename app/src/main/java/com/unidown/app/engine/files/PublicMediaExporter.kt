package com.unidown.app.engine.files

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.File

/**
 * Exports internal app files into Android public shared storage (Movies, Pictures, Music, Downloads)
 * via MediaStore so they appear immediately in both the system Files app and Gallery.
 */
object PublicMediaExporter {

    fun exportToDevice(context: Context, sourceFile: File, albumName: String = "UNI-Down"): Result<String> =
        exportInternal(context, sourceFile, albumName, returnUri = false)

    fun exportToDeviceAndGetUri(context: Context, sourceFile: File, albumName: String = "UNI-Down"): Result<String> =
        exportInternal(context, sourceFile, albumName, returnUri = true)

    private fun exportInternal(
        context: Context,
        sourceFile: File,
        albumName: String,
        returnUri: Boolean
    ): Result<String> {
        if (!sourceFile.exists() || sourceFile.length() <= 0L) {
            return Result.failure(IllegalStateException("Source file is missing or empty"))
        }
        val ext = sourceFile.extension.lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: when (ext) {
            "mp4", "mkv", "webm", "mov", "avi" -> "video/$ext"
            "jpg", "jpeg" -> "image/jpeg"
            "png", "webp", "gif" -> "image/$ext"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            else -> "application/octet-stream"
        }

        val cleanAlbum = albumName.replace(Regex("[\\\\/:*?\"<>|\\n\\r]+"), "_").trim().ifBlank { "UNI-Down" }
        val isVideo = mime.startsWith("video/")
        val isImage = mime.startsWith("image/")
        val isAudio = mime.startsWith("audio/")

        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val (collection, baseDir) = when {
                    isVideo -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MOVIES
                    isImage -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_PICTURES
                    isAudio -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MUSIC
                    else -> MediaStore.Downloads.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_DOWNLOADS
                }
                val relPath = "$baseDir/$cleanAlbum"
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, sourceFile.name)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(collection, values)
                    ?: throw IllegalStateException("MediaStore insert failed")
                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        sourceFile.inputStream().use { input -> input.copyTo(out) }
                    } ?: throw IllegalStateException("Unable to open MediaStore stream")
                    values.clear()
                    values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                } catch (t: Throwable) {
                    resolver.delete(uri, null, null)
                    throw t
                }
                if (returnUri) uri.toString() else relPath
            } else {
                val baseDir = when {
                    isVideo -> Environment.DIRECTORY_MOVIES
                    isImage -> Environment.DIRECTORY_PICTURES
                    isAudio -> Environment.DIRECTORY_MUSIC
                    else -> Environment.DIRECTORY_DOWNLOADS
                }
                @Suppress("DEPRECATION")
                val destDir = File(Environment.getExternalStoragePublicDirectory(baseDir), cleanAlbum).apply { mkdirs() }
                var candidate = File(destDir, sourceFile.name)
                if (candidate.exists()) {
                    candidate = File(destDir, "${sourceFile.nameWithoutExtension}_${System.currentTimeMillis()}.${sourceFile.extension}")
                }
                sourceFile.copyTo(candidate, overwrite = false)
                MediaScannerConnection.scanFile(context, arrayOf(candidate.absolutePath), arrayOf(mime), null)
                if (returnUri) candidate.absolutePath else "$baseDir/$cleanAlbum"
            }
        }
    }

    fun exportToSafTree(context: Context, sourceFile: File, treeUriString: String): Result<String> {
        if (!sourceFile.exists() || sourceFile.length() <= 0L) {
            return Result.failure(IllegalStateException("Source file is missing"))
        }
        return runCatching {
            val treeUri = Uri.parse(treeUriString)
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            val ext = sourceFile.extension.lowercase()
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
            val createdUri = DocumentsContract.createDocument(context.contentResolver, parentDocUri, mime, sourceFile.name)
                ?: throw IllegalStateException("Could not create document in selected folder")
            context.contentResolver.openOutputStream(createdUri)?.use { out ->
                sourceFile.inputStream().use { input -> input.copyTo(out) }
            } ?: throw IllegalStateException("Unable to open SAF output stream")
            createdUri.toString()
        }
    }
}
