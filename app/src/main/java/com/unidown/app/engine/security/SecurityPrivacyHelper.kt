package com.unidown.app.engine.security

import android.app.Activity
import android.content.Context
import android.os.Environment
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebStorage
import com.unidown.app.engine.instagram.InstagramSessionStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Central safety & privacy utilities for UNI-Down:
 * - Lossless JPEG EXIF/GPS/XMP metadata stripping
 * - `.nomedia` gallery-isolation enforcement
 * - Path traversal / private-dir boundary validation
 * - Window FLAG_SECURE toggle
 * - One-tap privacy wipe (sessions, cookies, WebStorage, temp caches)
 */
object SecurityPrivacyHelper {

    fun isValidSingleSegmentName(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == "." || trimmed == "..") return null
        if (trimmed.contains('/') || trimmed.contains('\\') || trimmed.contains('\u0000')) return null
        if (trimmed.contains("..")) return null
        return trimmed
    }

    fun isInsideDirectory(candidate: File, parentDir: File): Boolean {
        val parentPath = parentDir.toPath().toAbsolutePath().normalize()
        val childPath = candidate.toPath().toAbsolutePath().normalize()
        return childPath != parentPath && childPath.startsWith(parentPath)
    }

    fun isSafeUserFile(context: Context, file: File): Boolean {
        val norm = file.toPath().toAbsolutePath().normalize()
        val appData = runCatching { context.filesDir.parentFile?.toPath()?.toAbsolutePath()?.normalize() }.getOrNull()
        val filesNorm = context.filesDir.toPath().toAbsolutePath().normalize()
        val cacheNorm = context.cacheDir.toPath().toAbsolutePath().normalize()
        val vaultPreviewNorm = cacheNorm.resolve("vault_preview")
        if (norm.startsWith(vaultPreviewNorm)) return true
        if (norm.startsWith(filesNorm) || norm.startsWith(cacheNorm)) return false
        if (appData != null) {
            val sharedPrefs = appData.resolve("shared_prefs")
            val dbs = appData.resolve("databases")
            if (norm.startsWith(sharedPrefs) || norm.startsWith(dbs)) return false
        }
        return true
    }

    fun applySecureFlag(activity: Activity, enabled: Boolean) {
        if (enabled) {
            activity.window.setFlags(
                WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE
            )
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    fun syncNoMediaFile(context: Context, hideFromGallery: Boolean) {
        runCatching {
            val root = File(context.getExternalFilesDir(null), "UniDownFiles").apply { mkdirs() }
            val nomedia = File(root, ".nomedia")
            if (hideFromGallery) {
                if (!nomedia.exists()) nomedia.createNewFile()
            } else {
                if (nomedia.exists()) nomedia.delete()
            }
        }
    }

    /**
     * Losslessly strips APP1 (EXIF/GPS/XMP) and APP13 (IPTC) metadata segments from a JPEG file
     * without re-encoding image pixels.
     */
    fun stripJpegMetadata(file: File): Boolean {
        val ext = file.extension.lowercase()
        if (ext != "jpg" && ext != "jpeg") return false
        if (!file.exists() || file.length() < 4 || file.length() > 64L * 1024 * 1024) return false

        return runCatching {
            val bytes = FileInputStream(file).use { it.readBytes() }
            if (bytes.size < 4 || (bytes[0].toInt() and 0xFF) != 0xFF || (bytes[1].toInt() and 0xFF) != 0xD8) {
                return@runCatching false
            }

            val out = ByteArrayOutputStream(bytes.size)
            out.write(0xFF)
            out.write(0xD8)

            var pos = 2
            var strippedAny = false
            while (pos + 1 < bytes.size) {
                val b0 = bytes[pos].toInt() and 0xFF
                if (b0 != 0xFF) {
                    out.write(bytes, pos, bytes.size - pos)
                    break
                }
                while (pos < bytes.size && (bytes[pos].toInt() and 0xFF) == 0xFF) {
                    pos++
                }
                if (pos >= bytes.size) break
                val marker = bytes[pos].toInt() and 0xFF
                pos++

                // SOS (Start of Scan 0xDA) or EOI (0xD9): copy remainder untouched
                if (marker == 0xDA || marker == 0xD9) {
                    out.write(0xFF)
                    out.write(marker)
                    if (pos < bytes.size) {
                        out.write(bytes, pos, bytes.size - pos)
                    }
                    break
                }

                // Standalone markers (RST0..RST7, TEM)
                if (marker == 0x00 || marker == 0x01 || marker in 0xD0..0xD7) {
                    out.write(0xFF)
                    out.write(marker)
                    continue
                }

                if (pos + 1 >= bytes.size) break
                val segLen = ((bytes[pos].toInt() and 0xFF) shl 8) or (bytes[pos + 1].toInt() and 0xFF)
                if (segLen < 2 || pos + segLen > bytes.size) {
                    out.write(0xFF)
                    out.write(marker)
                    out.write(bytes, pos, bytes.size - pos)
                    break
                }

                // Strip APP1 (0xE1: EXIF/GPS/XMP) and APP13 (0xED: IPTC)
                if (marker == 0xE1 || marker == 0xED) {
                    strippedAny = true
                } else {
                    out.write(0xFF)
                    out.write(marker)
                    out.write(bytes, pos, segLen)
                }
                pos += segLen
            }

            if (strippedAny) {
                val tmp = File(file.parentFile, "${file.name}.clean.tmp")
                FileOutputStream(tmp).use { it.write(out.toByteArray()) }
                if (!tmp.renameTo(file)) {
                    tmp.copyTo(file, overwrite = true)
                    tmp.delete()
                }
            }
            strippedAny
        }.getOrDefault(false)
    }

    fun wipeAllPrivacyData(context: Context) {
        val app = context.applicationContext
        InstagramSessionStore(app).clear()
        SiteCookieStore(app).clearAll()
        app.getSharedPreferences("unidown_ig_cache", Context.MODE_PRIVATE).edit().clear().apply()
        runCatching {
            CookieManager.getInstance().apply {
                removeAllCookies(null)
                flush()
            }
            WebStorage.getInstance().deleteAllData()
        }
        runCatching { app.cacheDir?.deleteRecursively() }
        runCatching { app.externalCacheDir?.deleteRecursively() }
        runCatching {
            app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.listFiles()
                ?.filter { it.isDirectory && it.name.startsWith("tmp_") }
                ?.forEach { it.deleteRecursively() }
        }
    }
}
