package com.unidown.app.engine.extractor

import android.content.Context
import android.net.Uri
import com.google.gson.Gson
import com.unidown.app.UniDownApp
import com.unidown.app.data.model.DownloadInfoModel
import com.unidown.app.data.model.MediaLink
import com.unidown.app.data.model.MediaUrl
import com.unidown.app.data.model.PlaylistEntry
import com.unidown.app.data.model.SubtitleTrack
import com.unidown.app.data.model.UrlRequest
import com.unidown.app.engine.instagram.IgUrlKind
import com.unidown.app.engine.instagram.InstagramExtractor
import com.unidown.app.engine.instagram.InstagramLoginRequiredException
import com.unidown.app.engine.security.SiteCookieStore
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.mapper.VideoFormat
import com.yausername.youtubedl_android.mapper.VideoInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Hybrid standalone media extractor:
 * 1. Optional user-configured backend endpoint matching the original POST contract.
 * 2. Fast direct-file & HLS (.m3u8) resolution for direct media URLs.
 * 3. Embedded `youtubedl-android` (yt-dlp) for YouTube, TikTok, Instagram, X, Facebook, Reddit, etc.
 * 4. Generic HTTP/HTML scraper fallback for <video>, <audio>, og:video, and embedded media links.
 */
class SiteCookieRequiredException(
    val host: String,
    val targetUrl: String,
    message: String
) : Exception(message)

class MediaExtractorEngine(
    private val appContext: Context = UniDownApp.instance,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
) {
    private val gson = Gson()

    companion object {
        private const val UA =
            "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        private val DIRECT_EXTENSIONS = setOf(
            "mp4", "mkv", "webm", "mov", "avi", "mp3", "m4a", "wav", "aac", "ogg", "flac",
            "jpg", "jpeg", "png", "webp", "gif", "pdf", "zip", "rar", "7z", "apk", "txt", "json", "csv"
        )
    }

    suspend fun extract(rawInput: String, customApiUrl: String = ""): Result<DownloadInfoModel> =
        withContext(Dispatchers.IO) {
            val url = normalizeUrl(rawInput)
            if (url.isBlank()) return@withContext Result.failure(IllegalArgumentException("Invalid URL"))

            // 1. Optional user-supplied backend API matching the original Retrofit contract
            if (customApiUrl.isNotBlank()) {
                val remote = tryCustomApi(url, customApiUrl)
                if (remote != null && remote.links.isNotEmpty()) {
                    return@withContext Result.success(remote)
                }
            }

            // 2. Check if URL is directly an HLS playlist (.m3u8)
            val parsedUri = Uri.parse(url)
            val host = parsedUri.host ?: "Direct"
            val pathExt = parsedUri.lastPathSegment?.substringAfterLast('.', "")?.lowercase().orEmpty()

            if (pathExt == "m3u8" || url.contains(".m3u8", ignoreCase = true)) {
                val hls = parseHlsPlaylist(url, host)
                if (hls.links.isNotEmpty()) return@withContext Result.success(hls)
            }

            // 3. Fast path for direct downloadable media/document/archive files
            if (pathExt in DIRECT_EXTENSIONS) {
                val size = headContentLength(url)
                val title = parsedUri.lastPathSegment?.substringBeforeLast('.') ?: host
                return@withContext Result.success(
                    DownloadInfoModel(
                        title = title,
                        site = host,
                        url = url,
                        links = listOf(
                            MediaLink(
                                quality = pathExt.uppercase(),
                                extension = pathExt,
                                sizeBytes = size,
                                urls = listOf(MediaUrl(url = url, extension = pathExt))
                            )
                        )
                    )
                )
            }

            // 4. Dedicated Instagram extractor (public reels/posts/carousels + logged-in stories & private posts)
            val igParsed = InstagramExtractor.parseInput(rawInput)
            if (igParsed != null && igParsed.kind != IgUrlKind.PROFILE) {
                val igExtractor = InstagramExtractor(appContext)
                val igRes = igExtractor.extractAsDownloadInfo(
                    rawInput = rawInput,
                    fetchAllStories = igParsed.kind == IgUrlKind.STORY && igParsed.storyPk.isNullOrBlank()
                )
                igRes.onSuccess { info ->
                    if (info.links.isNotEmpty()) return@withContext Result.success(info)
                }.onFailure { err ->
                    if (err is InstagramLoginRequiredException) {
                        return@withContext Result.failure(err)
                    }
                }
            }

            // 5. Embedded yt-dlp extractor (handles YouTube, TikTok, Instagram, X, Facebook, etc.)
            val ytdlpRes = extractWithYtDlp(url, host)
            ytdlpRes.onSuccess { info ->
                if (info.links.isNotEmpty()) return@withContext Result.success(info)
            }.onFailure { err ->
                if (err is SiteCookieRequiredException) {
                    return@withContext Result.failure(err)
                }
            }
            val ytdlpError = ytdlpRes.exceptionOrNull()?.message

            // 6. Fallback: inspect HTTP response headers + HTML page scraping
            try {
                val cookieHeader = SiteCookieStore(appContext).getCookieHeaderForUrl(url)
                val reqBuilder = Request.Builder().url(url).header("User-Agent", UA)
                if (!cookieHeader.isNullOrBlank()) reqBuilder.header("Cookie", cookieHeader)
                val req = reqBuilder.build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        val msg = if (resp.code == 401 || resp.code == 403) {
                            return@withContext Result.failure(
                                SiteCookieRequiredException(host, url, ytdlpError ?: "Site requires sign-in (HTTP ${resp.code})")
                            )
                        } else {
                            ytdlpError ?: "HTTP ${resp.code}"
                        }
                        return@withContext Result.failure(IllegalStateException(msg))
                    }
                    val contentType = resp.header("Content-Type")?.lowercase().orEmpty()
                    val contentLength = resp.header("Content-Length")?.toLongOrNull()

                    if (contentType.contains("mpegurl")) {
                        val bodyText = resp.body?.string().orEmpty()
                        val hls = parseHlsText(url, host, bodyText)
                        if (hls.links.isNotEmpty()) return@withContext Result.success(hls)
                    }

                    if (!contentType.contains("text/html") && !contentType.contains("application/xhtml")) {
                        val ext = guessExtFromMime(contentType).ifBlank { pathExt.ifBlank { "bin" } }
                        val title = parsedUri.lastPathSegment?.substringBeforeLast('.') ?: host
                        return@withContext Result.success(
                            DownloadInfoModel(
                                title = title,
                                site = host,
                                url = url,
                                links = listOf(
                                    MediaLink(
                                        quality = ext.uppercase(),
                                        extension = ext,
                                        sizeBytes = contentLength,
                                        urls = listOf(MediaUrl(url = url, extension = ext))
                                    )
                                )
                            )
                        )
                    }

                    val html = resp.body?.string().orEmpty()
                    val scraped = scrapeHtmlForMedia(url, host, html)
                    if (scraped.links.isEmpty()) {
                        Result.failure(IllegalStateException(ytdlpError ?: "No downloadable media found"))
                    } else {
                        Result.success(scraped)
                    }
                }
            } catch (t: Throwable) {
                val msg = t.message.orEmpty()
                if (t is java.net.UnknownServiceException || msg.contains("CLEARTEXT", ignoreCase = true)) {
                    Result.failure(IllegalStateException("Cleartext HTTP links are blocked for security — try HTTPS"))
                } else {
                    Result.failure(if (!ytdlpError.isNullOrBlank()) IllegalStateException(ytdlpError) else t)
                }
            }
        }

    suspend fun extractSubtitles(targetUrl: String): List<SubtitleTrack> = withContext(Dispatchers.IO) {
        var ephemeralCookieFile: java.io.File? = null
        try {
            val initRes = YtDlpManager.ensureInitialized(appContext)
            if (initRes.isFailure) return@withContext emptyList()
            ephemeralCookieFile = SiteCookieStore(appContext).writeEphemeralNetscapeCookiesFile(targetUrl)
            val request = YoutubeDLRequest(targetUrl).apply {
                addOption("--no-playlist")
                addOption("--skip-download")
                addOption("--write-subs")
                addOption("--write-auto-subs")
                addOption("--dump-single-json")
                addOption("--no-warnings")
                if (ephemeralCookieFile != null) {
                    addOption("--cookies", ephemeralCookieFile.absolutePath)
                }
            }
            val response = YoutubeDL.getInstance().execute(request, null)
            val rawOut = response.out.orEmpty().trim()
            val jsonStart = rawOut.indexOf('{')
            if (jsonStart < 0) return@withContext emptyList()
            val root = org.json.JSONObject(rawOut.substring(jsonStart))
            val out = mutableListOf<SubtitleTrack>()
            val seenLangs = mutableSetOf<String>()
            val preferredLang = UniDownApp.instance.prefs.preferredSubtitleLang.value.lowercase()
            val priorityLangs = listOf(
                preferredLang, "en", "en-orig", "en-us", "en-gb",
                "ar", "es", "fr", "de", "pt", "ru", "ja", "ko", "zh-hans", "zh", "it", "tr", "hi"
            ).distinct()

            listOf("subtitles", "automatic_captions").forEach { key ->
                val obj = root.optJSONObject(key) ?: return@forEach
                val allKeys = mutableListOf<String>()
                val it = obj.keys()
                while (it.hasNext()) allKeys.add(it.next())
                val sortedKeys = allKeys.sortedWith(
                    compareBy<String>(
                        { lang ->
                            val idx = priorityLangs.indexOf(lang.lowercase())
                            if (idx >= 0) idx else Int.MAX_VALUE
                        },
                        { it.lowercase() }
                    )
                )
                for (lang in sortedKeys) {
                    if (lang.equals("live_chat", ignoreCase = true)) continue
                    if (!seenLangs.add(lang)) continue
                    val arr = obj.optJSONArray(lang) ?: continue
                    var chosenExt = ""
                    var chosenUrl = ""
                    for (i in 0 until arr.length()) {
                        val fmt = arr.optJSONObject(i) ?: continue
                        val ext = fmt.optString("ext").lowercase()
                        val url = fmt.optString("url")
                        if (url.isBlank()) continue
                        if (ext == "srt" || (ext == "vtt" && chosenExt != "srt") || chosenUrl.isBlank()) {
                            chosenExt = ext.ifBlank { "vtt" }
                            chosenUrl = url
                            if (ext == "srt") break
                        }
                    }
                    if (chosenUrl.isNotBlank()) {
                        out.add(SubtitleTrack(lang = lang, ext = chosenExt, url = chosenUrl))
                    }
                }
            }
            out.take(60)
        } catch (_: Throwable) {
            emptyList()
        } finally {
            ephemeralCookieFile?.delete()
        }
    }

    data class MediaChapter(val title: String, val startSec: Double, val endSec: Double)

    suspend fun extractChapters(targetUrl: String): List<MediaChapter> = withContext(Dispatchers.IO) {
        var ephemeralCookieFile: java.io.File? = null
        try {
            val initRes = YtDlpManager.ensureInitialized(appContext)
            if (initRes.isFailure) return@withContext emptyList()
            ephemeralCookieFile = SiteCookieStore(appContext).writeEphemeralNetscapeCookiesFile(targetUrl)
            val request = YoutubeDLRequest(targetUrl).apply {
                addOption("--no-playlist")
                addOption("--dump-single-json")
                addOption("--no-warnings")
                if (ephemeralCookieFile != null) addOption("--cookies", ephemeralCookieFile.absolutePath)
            }
            val response = YoutubeDL.getInstance().execute(request, null)
            val root = org.json.JSONObject(response.out.orEmpty())
            val arr = root.optJSONArray("chapters") ?: return@withContext emptyList()
            val out = mutableListOf<MediaChapter>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val s = obj.optDouble("start_time", -1.0)
                val e = obj.optDouble("end_time", -1.0)
                val title = obj.optString("title").ifBlank { "Chapter ${i + 1}" }
                if (s >= 0.0 && e > s + 0.5) {
                    out.add(MediaChapter(title = title, startSec = s, endSec = e))
                }
            }
            out
        } catch (_: Throwable) {
            emptyList()
        } finally {
            ephemeralCookieFile?.delete()
        }
    }

    suspend fun extractPlaylist(targetUrl: String): Result<List<PlaylistEntry>> = withContext(Dispatchers.IO) {
        var ephemeralCookieFile: java.io.File? = null
        try {
            val initRes = YtDlpManager.ensureInitialized(appContext)
            if (initRes.isFailure) {
                return@withContext Result.failure(initRes.exceptionOrNull() ?: IllegalStateException("yt-dlp init failed"))
            }
            ephemeralCookieFile = SiteCookieStore(appContext).writeEphemeralNetscapeCookiesFile(targetUrl)
            val request = YoutubeDLRequest(targetUrl).apply {
                addOption("--flat-playlist")
                addOption("--dump-single-json")
                addOption("--no-warnings")
                addOption("--playlist-end", "50")
                if (ephemeralCookieFile != null) {
                    addOption("--cookies", ephemeralCookieFile.absolutePath)
                }
            }
            val response = YoutubeDL.getInstance().execute(request, null)
            val root = org.json.JSONObject(response.out.orEmpty())
            val entries = root.optJSONArray("entries")
            val out = mutableListOf<PlaylistEntry>()
            if (entries != null) {
                for (i in 0 until entries.length()) {
                    val obj = entries.optJSONObject(i) ?: continue
                    val rawUrl = obj.optString("webpage_url").ifBlank { obj.optString("url") }
                    if (rawUrl.isBlank()) continue
                    val fullUrl = if (rawUrl.startsWith("http", true)) rawUrl
                    else if (targetUrl.contains("youtube.com", true) || targetUrl.contains("youtu.be", true)) "https://www.youtube.com/watch?v=$rawUrl"
                    else rawUrl
                    val title = obj.optString("title").ifBlank { "Item ${i + 1}" }
                    val dur = obj.optLong("duration", 0L)
                    out.add(PlaylistEntry(title = title, url = fullUrl, durationSec = dur))
                }
            }
            if (out.isEmpty()) Result.failure(IllegalStateException("No playlist entries found"))
            else Result.success(out)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            ephemeralCookieFile?.delete()
        }
    }

    suspend fun searchKeywords(query: String, limit: Int = 10): Result<List<PlaylistEntry>> = withContext(Dispatchers.IO) {
        try {
            val initRes = YtDlpManager.ensureInitialized(appContext)
            if (initRes.isFailure) {
                return@withContext Result.failure(initRes.exceptionOrNull() ?: IllegalStateException("Download engine initialization failed"))
            }
            val cleanQuery = query.trim()
            if (cleanQuery.isBlank()) return@withContext Result.failure(IllegalArgumentException("Empty query"))
            val request = YoutubeDLRequest("ytsearch$limit:$cleanQuery").apply {
                addOption("--flat-playlist")
                addOption("--dump-single-json")
                addOption("--no-warnings")
            }
            val response = YoutubeDL.getInstance().execute(request, null)
            val root = org.json.JSONObject(response.out.orEmpty())
            val entries = root.optJSONArray("entries")
            val out = mutableListOf<PlaylistEntry>()
            if (entries != null) {
                for (i in 0 until entries.length()) {
                    val obj = entries.optJSONObject(i) ?: continue
                    val rawUrl = obj.optString("webpage_url").ifBlank { obj.optString("url") }
                    if (rawUrl.isBlank()) continue
                    val fullUrl = if (rawUrl.startsWith("http", true)) rawUrl else "https://www.youtube.com/watch?v=$rawUrl"
                    val title = obj.optString("title").ifBlank { "Video ${i + 1}" }
                    val dur = obj.optLong("duration", 0L)
                    out.add(PlaylistEntry(title = title, url = fullUrl, durationSec = dur))
                }
            }
            if (out.isEmpty()) Result.failure(IllegalStateException("No search results found"))
            else Result.success(out)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private suspend fun extractWithYtDlp(targetUrl: String, fallbackHost: String): Result<DownloadInfoModel> {
        var ephemeralCookieFile: java.io.File? = null
        return try {
            val initRes = YtDlpManager.ensureInitialized(appContext)
            if (initRes.isFailure) {
                return Result.failure(initRes.exceptionOrNull() ?: IllegalStateException("Download engine failed to initialize"))
            }

            ephemeralCookieFile = SiteCookieStore(appContext).writeEphemeralNetscapeCookiesFile(targetUrl)
            val request = YoutubeDLRequest(targetUrl).apply {
                addOption("--no-playlist")
                addOption("--no-warnings")
                if (ephemeralCookieFile != null) {
                    addOption("--cookies", ephemeralCookieFile.absolutePath)
                }
            }
            val info: VideoInfo = YoutubeDL.getInstance().getInfo(request)
            val mapped = mapVideoInfo(info, targetUrl, fallbackHost)
            if (mapped != null && mapped.links.isNotEmpty()) {
                Result.success(mapped)
            } else {
                Result.failure(IllegalStateException("No streams returned for URL"))
            }
        } catch (t: Throwable) {
            val rawMsg = t.message?.lines()?.lastOrNull { it.isNotBlank() }?.trim().orEmpty()
            val lower = rawMsg.lowercase()
            val needsCookies = lower.contains("sign in") ||
                lower.contains("confirm your age") ||
                lower.contains("cookies") ||
                lower.contains("login") ||
                lower.contains("members-only") ||
                lower.contains("private") ||
                lower.contains("403")
            if (needsCookies) {
                Result.failure(
                    SiteCookieRequiredException(
                        host = fallbackHost,
                        targetUrl = targetUrl,
                        message = rawMsg.ifBlank { "Sign in required to access media on $fallbackHost" }
                    )
                )
            } else {
                Result.failure(IllegalStateException(rawMsg.ifBlank { "Extraction failed" }))
            }
        } finally {
            ephemeralCookieFile?.delete()
        }
    }

    private fun mapVideoInfo(
        info: VideoInfo,
        originalUrl: String,
        fallbackHost: String
    ): DownloadInfoModel? {
        val formats = info.formats.orEmpty().filter { fmt ->
            !fmt.url.isNullOrBlank() && fmt.ext != "mhtml" && fmt.vcodec != "images"
        }

        val audioFormats = formats.filter { fmt ->
            val a = fmt.acodec
            val v = fmt.vcodec
            !a.isNullOrBlank() && a != "none" && (v.isNullOrBlank() || v == "none")
        }.sortedWith(
            compareByDescending<VideoFormat> { (it.ext ?: "").equals("m4a", ignoreCase = true) }
                .thenByDescending { it.abr }
                .thenByDescending { it.tbr }
        )

        val bestAudio = audioFormats.firstOrNull()
        val links = mutableListOf<MediaLink>()

        val videoFormats = formats.filter { fmt ->
            val v = fmt.vcodec
            !v.isNullOrBlank() && v != "none"
        }

        // Keep the cleanest representative stream per resolution height (prefer MP4/H264 & combined audio)
        val byResolution = videoFormats
            .groupBy { fmt -> if (fmt.height > 0) fmt.height else -1 }
            .entries
            .sortedByDescending { it.key }

        val preferHighCodec = runCatching { UniDownApp.instance.prefs.preferredVideoCodec.value == "HIGH" }.getOrDefault(false)
        for ((height, candidates) in byResolution) {
            val sorted = candidates.sortedWith(
                compareByDescending<VideoFormat> { hasAudioTrack(it) }
                    .thenByDescending {
                        val vc = (it.vcodec ?: "").lowercase()
                        if (preferHighCodec) vc.startsWith("av01") || vc.startsWith("vp9") || vc.startsWith("vp09")
                        else vc.startsWith("avc")
                    }
                    .thenByDescending { (it.ext ?: "").equals("mp4", ignoreCase = true) }
                    .thenByDescending { !(it.url ?: "").contains(".m3u8", ignoreCase = true) }
                    .thenByDescending { it.fps }
                    .thenByDescending { it.tbr }
            )

            // If we have multiple candidates (e.g., 1080p60 + 1080p, or combined + non-watermarked), take top candidate
            val chosen = sorted.firstOrNull() ?: continue
            val chosenUrl = chosen.url ?: continue
            val isHls = chosenUrl.contains(".m3u8", ignoreCase = true)
            val chosenExt = if (isHls) "m3u8" else (chosen.ext?.lowercase()?.ifBlank { "mp4" } ?: "mp4")
            val headers = buildHeaders(chosen.httpHeaders, info.httpHeaders)
            val needsAudioMerge = !hasAudioTrack(chosen) && !isHls && bestAudio?.url != null

            val labelParts = buildList {
                if (height > 0) add("${height}p")
                if (chosen.fps > 30) add("${chosen.fps}fps")
                val note = chosen.formatNote?.takeIf { it.isNotBlank() && !it.equals("${height}p", ignoreCase = true) }
                if (note != null && !note.startsWith("DASH", ignoreCase = true)) add(note)
                if (needsAudioMerge) add("HD + Audio Merge")
                else if (isHls) add("HLS")
            }
            val qualityLabel = labelParts.joinToString(" • ").ifBlank { chosen.format ?: "Video" }

            val chosenSize = formatSize(chosen)
            val audioUrl = bestAudio?.url
            val urls = if (needsAudioMerge && !audioUrl.isNullOrBlank()) {
                val audioExt = bestAudio.ext?.lowercase()?.ifBlank { "m4a" } ?: "m4a"
                val audioHeaders = buildHeaders(bestAudio.httpHeaders, info.httpHeaders)
                listOf(
                    MediaUrl(url = chosenUrl, extension = chosenExt, request = headers),
                    MediaUrl(url = audioUrl, extension = audioExt, request = audioHeaders)
                )
            } else {
                listOf(MediaUrl(url = chosenUrl, extension = chosenExt, request = headers))
            }

            val totalEstimatedSize = when {
                chosenSize != null && needsAudioMerge -> chosenSize + (formatSize(bestAudio) ?: 0L)
                chosenSize != null -> chosenSize
                else -> null
            }

            links.add(
                MediaLink(
                    quality = qualityLabel,
                    extension = if (needsAudioMerge || isHls) "mp4" else chosenExt,
                    sizeBytes = totalEstimatedSize,
                    thumbnail = info.thumbnail,
                    urls = urls
                )
            )
            if (links.size >= 10) break
        }

        // Add top audio-only downloads (1-tap Tagged MP3 + native M4A/WEBM)
        bestAudio?.url?.let { bestAudioUrl ->
            val srcExt = bestAudio.ext?.lowercase()?.ifBlank { "m4a" } ?: "m4a"
            links.add(
                MediaLink(
                    quality = "Audio MP3 (320 kbps · Cover + Tags)",
                    extension = "mp3",
                    sizeBytes = formatSize(bestAudio),
                    thumbnail = info.thumbnail,
                    urls = listOf(
                        MediaUrl(
                            url = bestAudioUrl,
                            extension = srcExt,
                            request = buildHeaders(bestAudio.httpHeaders, info.httpHeaders)
                        )
                    )
                )
            )
        }
        audioFormats
            .distinctBy { it.ext?.lowercase() }
            .take(2)
            .forEach { audioFmt ->
                val aUrl = audioFmt.url ?: return@forEach
                val ext = audioFmt.ext?.lowercase()?.ifBlank { "m4a" } ?: "m4a"
                val kbps = audioFmt.abr.takeIf { it > 0 } ?: audioFmt.tbr
                val q = buildString {
                    append("Audio ${ext.uppercase()}")
                    if (kbps > 0) append(" (${kbps} kbps)")
                }
                links.add(
                    MediaLink(
                        quality = q,
                        extension = ext,
                        sizeBytes = formatSize(audioFmt),
                        thumbnail = info.thumbnail,
                        urls = listOf(
                            MediaUrl(
                                url = aUrl,
                                extension = ext,
                                request = buildHeaders(audioFmt.httpHeaders, info.httpHeaders)
                            )
                        )
                    )
                )
            }

        // Fallback if extractor returned a single direct URL in VideoInfo.url
        if (links.isEmpty() && !info.url.isNullOrBlank()) {
            val directUrl = info.url!!
            val isHls = directUrl.contains(".m3u8", ignoreCase = true)
            val ext = if (isHls) "mp4" else (info.ext?.lowercase()?.ifBlank { "mp4" } ?: "mp4")
            links.add(
                MediaLink(
                    quality = info.resolution?.ifBlank { null } ?: "Best Quality",
                    extension = ext,
                    sizeBytes = info.fileSize.takeIf { it > 0 } ?: info.fileSizeApproximate.takeIf { it > 0 },
                    thumbnail = info.thumbnail,
                    urls = listOf(
                        MediaUrl(
                            url = directUrl,
                            extension = if (isHls) "m3u8" else ext,
                            request = buildHeaders(null, info.httpHeaders)
                        )
                    )
                )
            )
        }

        if (links.isEmpty()) return null

        val siteName = info.extractorKey?.ifBlank { null }
            ?: info.extractor?.ifBlank { null }
            ?: fallbackHost

        return DownloadInfoModel(
            title = info.title?.ifBlank { null } ?: fallbackHost,
            site = siteName,
            url = info.webpageUrl?.ifBlank { null } ?: originalUrl,
            username = info.uploader.orEmpty(),
            thumbnail = info.thumbnail,
            links = links
        )
    }

    private fun hasAudioTrack(fmt: VideoFormat): Boolean {
        val ac = fmt.acodec
        return !ac.isNullOrBlank() && ac != "none"
    }

    private fun formatSize(fmt: VideoFormat?): Long? {
        if (fmt == null) return null
        return fmt.fileSize.takeIf { it > 0 } ?: fmt.fileSizeApproximate.takeIf { it > 0 }
    }

    private fun buildHeaders(
        primary: Map<String, String>?,
        fallback: Map<String, String>?
    ): UrlRequest? {
        val merged = linkedMapOf<String, String>()
        fallback?.forEach { (k, v) -> merged[k] = v }
        primary?.forEach { (k, v) -> merged[k] = v }
        return if (merged.isEmpty()) null else UrlRequest(headers = merged)
    }

    private fun tryCustomApi(targetUrl: String, apiUrl: String): DownloadInfoModel? {
        return try {
            val form = FormBody.Builder()
                .add("url", targetUrl)
                .add("version", "10.21")
                .add("os", "Android")
                .add("source", "search")
                .build()
            val req = Request.Builder().url(apiUrl).post(form).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                gson.fromJson(body, DownloadInfoModel::class.java)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun headContentLength(url: String): Long? {
        return try {
            val req = Request.Builder().url(url).head().header("User-Agent", UA).build()
            client.newCall(req).execute().use { resp ->
                resp.header("Content-Length")?.toLongOrNull()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseHlsPlaylist(url: String, host: String): DownloadInfoModel {
        val req = Request.Builder().url(url).header("User-Agent", UA).build()
        val text = client.newCall(req).execute().use { it.body?.string().orEmpty() }
        return parseHlsText(url, host, text)
    }

    private fun parseHlsText(baseUrl: String, host: String, playlistText: String): DownloadInfoModel {
        val links = mutableListOf<MediaLink>()
        val lines = playlistText.lines().map { it.trim() }
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.startsWith("#EXT-X-STREAM-INF:")) {
                val resMatch = Regex("RESOLUTION=(\\d+x\\d+)").find(line)?.groupValues?.get(1)
                val bwMatch = Regex("BANDWIDTH=(\\d+)").find(line)?.groupValues?.get(1)?.toLongOrNull()
                val nextLine = lines.getOrNull(i + 1)
                if (!nextLine.isNullOrBlank() && !nextLine.startsWith("#")) {
                    val resolved = resolveRelativeUrl(baseUrl, nextLine)
                    val label = resMatch ?: bwMatch?.let { "${it / 1000} kbps" } ?: "HLS"
                    links.add(
                        MediaLink(
                            quality = "$label (HLS → MP4)",
                            extension = "mp4",
                            urls = listOf(MediaUrl(url = resolved, extension = "m3u8"))
                        )
                    )
                    i++
                }
            }
            i++
        }
        if (links.isEmpty() && playlistText.contains("#EXTM3U")) {
            links.add(
                MediaLink(
                    quality = "HLS Stream → MP4",
                    extension = "mp4",
                    urls = listOf(MediaUrl(url = baseUrl, extension = "m3u8"))
                )
            )
        }
        return DownloadInfoModel(
            title = Uri.parse(baseUrl).lastPathSegment?.substringBeforeLast('.') ?: "HLS_Stream",
            site = host,
            url = baseUrl,
            links = links
        )
    }

    private fun scrapeHtmlForMedia(pageUrl: String, host: String, html: String): DownloadInfoModel {
        val title = Regex("<title>(.*?)</title>", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)?.trim()?.take(80)
            ?: host
        val ogImage = Regex("property=[\"']og:image[\"']\\s+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)

        val candidates = linkedSetOf<String>()
        val patterns = listOf(
            Regex("property=[\"']og:video(?::secure_url)?[\"']\\s+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE),
            Regex("name=[\"']twitter:player:stream[\"']\\s+content=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE),
            Regex("<(?:video|audio|source)[^>]+src=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE),
            Regex("https?://[^\\s\"'<>]+\\.(?:mp4|m3u8|webm|mp3|m4a)(?:\\?[^\\s\"'<>]*)?", RegexOption.IGNORE_CASE)
        )
        patterns.forEach { regex ->
            regex.findAll(html).forEach { m ->
                val raw = m.groupValues.lastOrNull()?.replace("\\u002F", "/")?.replace("\\/", "/") ?: ""
                if (raw.isNotBlank() && !raw.startsWith("data:")) {
                    candidates.add(resolveRelativeUrl(pageUrl, raw))
                }
            }
        }

        val links = candidates.take(12).mapIndexed { index, mediaUrl ->
            val cleanExt = Uri.parse(mediaUrl).lastPathSegment?.substringAfterLast('.', "")
                ?.lowercase()?.takeIf { it in DIRECT_EXTENSIONS || it == "m3u8" } ?: "mp4"
            val isHls = cleanExt == "m3u8"
            MediaLink(
                quality = if (isHls) "HLS Stream #${index + 1}" else "${cleanExt.uppercase()} #${index + 1}",
                extension = if (isHls) "mp4" else cleanExt,
                thumbnail = ogImage,
                urls = listOf(MediaUrl(url = mediaUrl, extension = cleanExt))
            )
        }

        return DownloadInfoModel(
            title = title,
            site = host,
            url = pageUrl,
            thumbnail = ogImage,
            links = links
        )
    }

    private fun resolveRelativeUrl(base: String, rel: String): String {
        return try {
            java.net.URL(java.net.URL(base), rel).toString()
        } catch (_: Exception) {
            rel
        }
    }

    private fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed else "https://$trimmed"
    }

    private fun guessExtFromMime(mime: String): String = when {
        mime.contains("mp4") -> "mp4"
        mime.contains("webm") -> "webm"
        mime.contains("mpeg") -> "mp3"
        mime.contains("audio/mp4") || mime.contains("aac") -> "m4a"
        mime.contains("ogg") -> "ogg"
        mime.contains("pdf") -> "pdf"
        mime.contains("gif") -> "gif"
        mime.contains("png") -> "png"
        mime.contains("jpeg") || mime.contains("jpg") -> "jpg"
        mime.contains("zip") -> "zip"
        mime.contains("json") -> "json"
        else -> ""
    }
}
