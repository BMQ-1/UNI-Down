package com.unidown.app.ui.common

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.unidown.app.engine.files.FileManagerRepository
import com.unidown.app.ui.editors.ImageEditorActivity
import com.unidown.app.ui.editors.VideoEditorActivity
import com.unidown.app.ui.player.MediaPlayerActivity
import com.unidown.app.ui.viewers.DocViewerActivity
import com.unidown.app.ui.viewers.GifViewerActivity
import com.unidown.app.ui.viewers.PdfViewerActivity
import com.unidown.app.ui.viewers.TextEditorActivity
import java.io.File
import java.util.Locale
import kotlin.math.log10
import kotlin.math.pow

object FormatUtils {
    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        val digitGroups = (log10(bytes.toDouble()) / log10(1024.0)).toInt().coerceIn(0, units.lastIndex)
        return String.format(Locale.US, "%.1f %s", bytes / 1024.0.pow(digitGroups.toDouble()), units[digitGroups])
    }

    fun formatDuration(seconds: Double?): String {
        if (seconds == null || seconds <= 0) return "--:--"
        val total = seconds.toInt()
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%02d:%02d", m, s)
    }

    fun formatEta(etaMs: Long): String {
        if (etaMs <= 0L) return ""
        val sec = (etaMs / 1000L).toInt()
        val m = sec / 60
        val s = sec % 60
        return if (m > 0) "${m}m ${s}s" else "${s}s"
    }

    fun shareFile(context: Context, file: File) {
        runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "*/*"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, file.name))
        }
    }

    fun openFileWithBuiltInViewer(context: Context, file: File) {
        val ext = file.extension.lowercase()
        val intent = when {
            ext in FileManagerRepository.VIDEO_EXTS || ext in FileManagerRepository.AUDIO_EXTS ->
                Intent(context, MediaPlayerActivity::class.java).putExtra("file_path", file.absolutePath)
            ext == "pdf" ->
                Intent(context, PdfViewerActivity::class.java).putExtra("file_path", file.absolutePath)
            ext == "gif" ->
                Intent(context, GifViewerActivity::class.java).putExtra("file_path", file.absolutePath)
            ext in setOf("jpg", "jpeg", "png", "webp", "bmp", "heic") ->
                Intent(context, ImageEditorActivity::class.java).putExtra("file_path", file.absolutePath)
            ext in setOf("txt", "log", "srt", "vtt", "md", "json", "csv", "kt", "java", "py", "js", "xml", "html", "css", "ini", "cfg") ->
                Intent(context, TextEditorActivity::class.java).putExtra("file_path", file.absolutePath)
            ext in FileManagerRepository.DOC_EXTS ->
                Intent(context, DocViewerActivity::class.java).putExtra("file_path", file.absolutePath)
            else -> null
        }

        if (intent != null) {
            context.startActivity(intent)
        } else {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "*/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            runCatching { context.startActivity(Intent.createChooser(viewIntent, file.name)) }
        }
    }

    fun openVideoEditor(context: Context, file: File) {
        context.startActivity(
            Intent(context, VideoEditorActivity::class.java).putExtra("file_path", file.absolutePath)
        )
    }

    fun openImageEditor(context: Context, file: File) {
        context.startActivity(
            Intent(context, ImageEditorActivity::class.java).putExtra("file_path", file.absolutePath)
        )
    }

    fun openTextEditor(context: Context, file: File) {
        context.startActivity(
            Intent(context, TextEditorActivity::class.java).putExtra("file_path", file.absolutePath)
        )
    }
}
