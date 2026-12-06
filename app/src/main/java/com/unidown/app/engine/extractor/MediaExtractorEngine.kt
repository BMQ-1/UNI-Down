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

        internal fun isTikTokUrl(url: String): Boolean {
            val lower = url.lowercase()
            return lower.contains("tiktok.com") || lower.contains("tiktokv.com")
        }

        internal fun parseTikWmJson(
            root: org.json.JSONObject,
            originalUrl: String
        ): DownloadInfoModel? {
            if (root.optInt("code", -1) != 0) return null
            val data = root.optJSONObject("data") ?: return null

            fun resolveMediaUrl(raw: String?): String? {
                val trimmed = raw?.trim().orEmpty()
                if (trimmed.isBlank()) return null
                return if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
                    trimmed
                } else if (trimmed.startsWith("/")) {
                    "https://www.tikwm.com$trimmed"
                } else {
                    null
                }
            }

            val title = data.optString("title").trim().ifBlank {
                "TikTok_${data.optString("id").ifBlank { "Video" }}"
            }
            val authorObj = data.optJSONObject("author")
            val uploader = authorObj?.optString("unique_id")?.takeIf { it.isNotBlank() }?.let { "@$it" }
                ?: authorObj?.optString("nickname")?.takeIf { it.isNotBlank() }
                ?: ""
            val thumbnail = resolveMediaUrl(data.optString("cover"))
                ?: resolveMediaUrl(data.optString("origin_cover"))
            val durationSec = data.optLong("duration", 0L).takeIf { it > 0L }

            val links = mutableListOf<MediaLink>()
            val headers = UrlRequest(headers = mapOf("User-Agent" to UA, "Referer" to "https://www.tikwm.com/"))

            val imagesArr = data.optJSONArray("images")
            if (imagesArr != null && imagesArr.length() > 0) {
                for (i in 0 until imagesArr.length()) {
                    val imgUrl = resolveMediaUrl(imagesArr.optString(i)) ?: continue
                    links.add(
                        MediaLink(
                            quality = "Photo #${i + 1}",
                            extension = "jpg",
                            thumbnail = imgUrl,
                            urls = listOf(MediaUrl(url = imgUrl, extension = "jpg", request = headers)),
                            hasWatermark = false
                        )
                    )
                }
            }

            val hdPlay = resolveMediaUrl(data.optString("hdplay"))
            val sdPlay = resolveMediaUrl(data.optString("play"))
            val wmPlay = resolveMediaUrl(data.optString("wmplay"))
            val musicUrl = resolveMediaUrl(data.optString("music"))
                ?: resolveMediaUrl(data.optJSONObject("music_info")?.optString("play"))

            if (hdPlay != null) {
                links.add(
                    MediaLink(
                        quality = "HD 1080p",
                        extension = "mp4",
                        sizeBytes = data.optLong("hd_size", -1L).takeIf { it > 0L },
                        thumbnail = thumbnail,
                        urls = listOf(MediaUrl(url = hdPlay, extension = "mp4", request = headers)),
                        vcodec = "H.264",
                        acodec = "AAC",
                        hasWatermark = false
                    )
                )
            }
            if (sdPlay != null && sdPlay != hdPlay) {
                links.add(
                    MediaLink(
                        quality = "Standard MP4",
                        extension = "mp4",
                        sizeBytes = data.optLong("size", -1L).takeIf { it > 0L },
                        thumbnail = thumbnail,
                        urls = listOf(MediaUrl(url = sdPlay, extension = "mp4", request = headers)),
                        vcodec = "H.264",
                        acodec = "AAC",
                        hasWatermark = false
                    )
                )
            }
            if (wmPlay != null) {
                links.add(
                    MediaLink(
                        quality = "Original (Watermarked)",
                        extension = "mp4",
                        sizeBytes = data.optLong("wm_size", -1L).takeIf { it > 0L },
                        thumbnail = thumbnail,
                        urls = listOf(MediaUrl(url = wmPlay, extension = "mp4", request = headers)),
                        vcodec = "H.264",
                        acodec = "AAC",
                        hasWatermark = true
                    )
                )
            }
            if (musicUrl != null) {
                links.add(
                    MediaLink(
                        quality = "Original Sound (MP3)",
                        extension = "mp3",
                        thumbnail = thumbnail,
                        urls = listOf(MediaUrl(url = musicUrl, extension = "mp3", request = headers)),
                        acodec = "MP3",
                        isAudioOnly = true
                    )
                )
            }

            if (links.isEmpty()) return null
            return DownloadInfoModel(
                title = title,
                site = "TikTok",
                url = originalUrl,
                username = uploader,
                thumbnail = thumbnail,
                links = links,
                durationSec = durationSec
            )
        }

        internal fun normalizeVideoCodec(vcodec: String?): String? {
            val vc = vcodec?.trim()?.lowercase().orEmpty()
            if (vc.isBlank() || vc == "none") return null
            return when {
                vc.startsWith("avc") || vc.contains("h264") -> "H.264"
                vc.startsWith("av01") -> "AV1"
                vc.startsWith("vp9") || vc.startsWith("vp09") -> "VP9"
                vc.startsWith("hev1") || vc.startsWith("hvc1") || vc.contains("hevc") || vc.contains("bytevc1") -> "HEVC"
                else -> null
            }
        }

        internal fun normalizeAudioCodec(acodec: String?): String? {
            val ac = acodec?.trim()?.lowercase().orEmpty()
            if (ac.isBlank() || ac == "none") return null
            return when {
                ac.startsWith("mp4a") || ac.contains("aac") -> "AAC"
                ac.contains("opus") -> "Opus"
                ac.contains("mp3") -> "MP3"
                ac.contains("vorbis") -> "Vorbis"
                else -> null
            }
        }

        internal fun parseSubtitlesFromJson(
            root: org.json.JSONObject,
            preferredLang: String = "en"
        ): List<SubtitleTrack> {
            val out = mutableListOf<SubtitleTrack>()
            val seenLangs = mutableSetOf<String>()
            val prefLower = preferredLang.lowercase()
            val priorityLangs = listOf(
                prefLower, "en", "en-orig", "en-us", "en-gb",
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
            return out.take(60)
        }

        private fun buildJsonHeaders(
            fmtHeaders: org.json.JSONObject?,
            rootHeaders: org.json.JSONObject?,
            fmtCookies: String?,
            rootCookies: String?,
            isTikTok: Boolean
        ): UrlRequest? {
            val merged = linkedMapOf<String, String>()
            rootHeaders?.let { h ->
                val it = h.keys()
                while (it.hasNext()) {
                    val k = it.next()
                    val v = h.optString(k)
                    if (v.isNotBlank()) merged[k] = v
                }
            }
            fmtHeaders?.let { h ->
                val it = h.keys()
                while (it.hasNext()) {
                    val k = it.next()
                    val v = h.optString(k)
                    if (v.isNotBlank()) merged[k] = v
                }
            }
            val effectiveCookies = fmtCookies?.takeIf { it.isNotBlank() }
                ?: rootCookies?.takeIf { it.isNotBlank() }
            if (effectiveCookies != null && merged.keys.none { it.equals("Cookie", ignoreCase = true) }) {
                merged["Cookie"] = effectiveCookies
            }
            if (isTikTok && merged.keys.none { it.equals("Referer", ignoreCase = true) }) {
                merged["Referer"] = "https://www.tiktok.com/"
            }
            return if (merged.isEmpty()) null else UrlRequest(headers = merged)
        }

        private fun jsonFormatSize(fmt: org.json.JSONObject?): Long? {
            if (fmt == null) return null
            val exact = fmt.optLong("filesize", -1L)
            if (exact > 0L) return exact
            val approx = fmt.optLong("filesize_approx", -1L)
            return if (approx > 0L) approx else null
        }

        private fun jsonHasAudio(fmt: org.json.JSONObject): Boolean {
            val ac = fmt.optString("acodec")
            return ac.isNotBlank() && !ac.equals("none", ignoreCase = true)
        }

        internal fun parseYtDlpJson(
            root: org.json.JSONObject,
            originalUrl: String,
            fallbackHost: String,
            preferHighCodec: Boolean = false,
            preferredSubtitleLang: String = "en"
        ): DownloadInfoModel? {
            val extractorKey = root.optString("extractor_key").ifBlank { root.optString("extractor") }
            val webpageUrl = root.optString("webpage_url").ifBlank { originalUrl }
            val isTikTok = extractorKey.contains("tiktok", ignoreCase = true) ||
                webpageUrl.contains("tiktok.com", ignoreCase = true) ||
                originalUrl.contains("tiktok.com", ignoreCase = true)

            val rootCookies = root.optString("cookies").takeIf { it.isNotBlank() }
            val rootHeaders = root.optJSONObject("http_headers")
            val thumbnail = root.optString("thumbnail").takeIf { it.isNotBlank() }
            val durationSec = root.optDouble("duration", 0.0).toLong().takeIf { it > 0L }

            val formatsArr = root.optJSONArray("formats")
            val formats = mutableListOf<org.json.JSONObject>()
            if (formatsArr != null) {
                for (i in 0 until formatsArr.length()) {
                    val fmt = formatsArr.optJSONObject(i) ?: continue
                    val fUrl = fmt.optString("url")
                    val ext = fmt.optString("ext").lowercase()
                    val vcodec = fmt.optString("vcodec").lowercase()
                    if (fUrl.isNotBlank() && ext != "mhtml" && vcodec != "images") {
                        formats.add(fmt)
                    }
                }
            }

            val audioFormats = formats.filter { fmt ->
                val a = fmt.optString("acodec")
                val v = fmt.optString("vcodec")
                a.isNotBlank() && !a.equals("none", true) && (v.isBlank() || v.equals("none", true))
            }.sortedWith(
                compareByDescending<org.json.JSONObject> { it.optString("ext").equals("m4a", ignoreCase = true) }
                    .thenByDescending { it.optDouble("abr", 0.0) }
                    .thenByDescending { it.optDouble("tbr", 0.0) }
            )

            val bestAudio = audioFormats.firstOrNull()
            val links = mutableListOf<MediaLink>()

            val videoFormats = formats.filter { fmt ->
                val v = fmt.optString("vcodec")
                v.isNotBlank() && !v.equals("none", ignoreCase = true)
            }

            val byResolution = videoFormats
                .groupBy { fmt -> fmt.optInt("height", 0).let { if (it > 0) it else -1 } }
                .entries
                .sortedByDescending { it.key }

            for ((height, candidates) in byResolution) {
                val sorted = candidates.sortedWith(
                    compareByDescending<org.json.JSONObject> { fmt ->
                        if (!isTikTok) true
                        else {
                            val fid = fmt.optString("format_id").lowercase()
                            val fnote = fmt.optString("format_note").lowercase()
                            !(fid.contains("watermark") || fid.contains("download") || fnote.contains("watermark"))
                        }
                    }
                        .thenByDescending { jsonHasAudio(it) }
                        .thenByDescending {
                            val vc = it.optString("vcodec").lowercase()
                            if (preferHighCodec) vc.startsWith("av01") || vc.startsWith("vp9") || vc.startsWith("vp09")
                            else vc.startsWith("avc")
                        }
                        .thenByDescending { it.optString("ext").equals("mp4", ignoreCase = true) }
                        .thenByDescending { !it.optString("url").contains(".m3u8", ignoreCase = true) }
                        .thenByDescending { it.optDouble("fps", 0.0) }
                        .thenByDescending { it.optDouble("tbr", 0.0) }
                )

                val chosen = sorted.firstOrNull() ?: continue
                val chosenUrl = chosen.optString("url").takeIf { it.isNotBlank() } ?: continue
                val chosenId = chosen.optString("format_id").takeIf { it.isNotBlank() }
                val chosenNote = chosen.optString("format_note").takeIf { it.isNotBlank() }
                val isHls = chosenUrl.contains(".m3u8", ignoreCase = true)
                val chosenExt = if (isHls) "m3u8" else chosen.optString("ext").lowercase().ifBlank { "mp4" }
                val headers = buildJsonHeaders(
                    fmtHeaders = chosen.optJSONObject("http_headers"),
                    rootHeaders = rootHeaders,
                    fmtCookies = chosen.optString("cookies").takeIf { it.isNotBlank() },
                    rootCookies = rootCookies,
                    isTikTok = isTikTok
                )
                val needsAudioMerge = !jsonHasAudio(chosen) && !isHls && bestAudio?.optString("url")?.isNotBlank() == true
                val fpsInt = chosen.optDouble("fps", 0.0).toInt().takeIf { it > 0 }
                val vcodecLabel = normalizeVideoCodec(chosen.optString("vcodec"))
                val acodecLabel = when {
                    needsAudioMerge -> normalizeAudioCodec(bestAudio?.optString("acodec"))
                    jsonHasAudio(chosen) -> normalizeAudioCodec(chosen.optString("acodec"))
                    else -> null
                }
                val hasWatermark = if (isTikTok) {
                    val fid = chosenId.orEmpty().lowercase()
                    val fn = chosenNote.orEmpty().lowercase()
                    fid.contains("watermark") || fid.contains("download") || fn.contains("watermark")
                } else null

                val labelParts = buildList {
                    if (height > 0) add("${height}p")
                    if (fpsInt != null && fpsInt > 30) add("${fpsInt}fps")
                    val cleanNote = chosenNote?.takeIf { !it.equals("${height}p", ignoreCase = true) }
                    if (cleanNote != null && !cleanNote.startsWith("DASH", ignoreCase = true) && !cleanNote.contains("watermark", ignoreCase = true)) {
                        add(cleanNote)
                    }
                    if (needsAudioMerge) add("HD + Audio Merge")
                    else if (isHls) add("HLS")
                }
                val qualityLabel = labelParts.joinToString(" • ").ifBlank { chosen.optString("format").ifBlank { "Video" } }

                val chosenSize = jsonFormatSize(chosen)
                val audioUrl = bestAudio?.optString("url")?.takeIf { it.isNotBlank() }
                val urls = if (needsAudioMerge && audioUrl != null) {
                    val audioExt = bestAudio.optString("ext").lowercase().ifBlank { "m4a" }
                    val audioHeaders = buildJsonHeaders(
                        fmtHeaders = bestAudio.optJSONObject("http_headers"),
                        rootHeaders = rootHeaders,
                        fmtCookies = bestAudio.optString("cookies").takeIf { it.isNotBlank() },
                        rootCookies = rootCookies,
                        isTikTok = isTikTok
                    )
                    listOf(
                        MediaUrl(url = chosenUrl, extension = chosenExt, request = headers, formatId = chosenId),
                        MediaUrl(
                            url = audioUrl,
                            extension = audioExt,
                            request = audioHeaders,
                            formatId = bestAudio.optString("format_id").takeIf { it.isNotBlank() }
                        )
                    )
                } else {
                    listOf(MediaUrl(url = chosenUrl, extension = chosenExt, request = headers, formatId = chosenId))
                }

                val totalEstimatedSize = when {
                    chosenSize != null && needsAudioMerge -> chosenSize + (jsonFormatSize(bestAudio) ?: 0L)
                    chosenSize != null -> chosenSize
                    else -> null
                }

                links.add(
                    MediaLink(
                        quality = qualityLabel,
                        extension = if (needsAudioMerge || isHls) "mp4" else chosenExt,
                        sizeBytes = totalEstimatedSize,
                        thumbnail = thumbnail,
                        urls = urls,
                        formatId = chosenId,
                        vcodec = vcodecLabel,
                        acodec = acodecLabel,
                        fps = fpsInt,
                        isAudioOnly = false,
                        hasWatermark = hasWatermark
                    )
                )
                if (links.size >= 10) break
            }

            bestAudio?.optString("url")?.takeIf { it.isNotBlank() }?.let { bestAudioUrl ->
                val srcExt = bestAudio.optString("ext").lowercase().ifBlank { "m4a" }
                val bestAudioId = bestAudio.optString("format_id").takeIf { it.isNotBlank() }
                val bestAudioHeaders = buildJsonHeaders(
                    fmtHeaders = bestAudio.optJSONObject("http_headers"),
                    rootHeaders = rootHeaders,
                    fmtCookies = bestAudio.optString("cookies").takeIf { it.isNotBlank() },
                    rootCookies = rootCookies,
                    isTikTok = isTikTok
                )
                links.add(
                    MediaLink(
                        quality = "Audio MP3 (320 kbps · Cover + Tags)",
                        extension = "mp3",
                        sizeBytes = jsonFormatSize(bestAudio),
                        thumbnail = thumbnail,
                        urls = listOf(
                            MediaUrl(
                                url = bestAudioUrl,
                                extension = srcExt,
                                request = bestAudioHeaders,
                                formatId = bestAudioId
                            )
                        ),
                        formatId = bestAudioId,
                        acodec = "MP3",
                        isAudioOnly = true
                    )
                )
            }

            audioFormats
                .distinctBy { it.optString("ext").lowercase() }
                .take(2)
                .forEach { audioFmt ->
                    val aUrl = audioFmt.optString("url").takeIf { it.isNotBlank() } ?: return@forEach
                    val ext = audioFmt.optString("ext").lowercase().ifBlank { "m4a" }
                    val abr = audioFmt.optDouble("abr", 0.0)
                    val tbr = audioFmt.optDouble("tbr", 0.0)
                    val kbps = (if (abr > 0.0) abr else tbr).toInt()
                    val q = buildString {
                        append("Audio ${ext.uppercase()}")
                        if (kbps > 0) append(" (${kbps} kbps)")
                    }
                    val audioId = audioFmt.optString("format_id").takeIf { it.isNotBlank() }
                    links.add(
                        MediaLink(
                            quality = q,
                            extension = ext,
                            sizeBytes = jsonFormatSize(audioFmt),
                            thumbnail = thumbnail,
                            urls = listOf(
                                MediaUrl(
                                    url = aUrl,
                                    extension = ext,
                                    request = buildJsonHeaders(
                                        fmtHeaders = audioFmt.optJSONObject("http_headers"),
                                        rootHeaders = rootHeaders,
                                        fmtCookies = audioFmt.optString("cookies").takeIf { it.isNotBlank() },
                                        rootCookies = rootCookies,
                                        isTikTok = isTikTok
                                    ),
                                    formatId = audioId
                                )
                            ),
                            formatId = audioId,
                            acodec = normalizeAudioCodec(audioFmt.optString("acodec")),
                            isAudioOnly = true
                        )
                    )
                }

            if (links.isEmpty()) {
                val directUrl = root.optString("url").takeIf { it.isNotBlank() }
                if (directUrl != null) {
                    val isHls = directUrl.contains(".m3u8", ignoreCase = true)
                    val ext = if (isHls) "mp4" else root.optString("ext").lowercase().ifBlank { "mp4" }
                    val directSize = root.optLong("filesize", -1L).takeIf { it > 0L }
                        ?: root.optLong("filesize_approx", -1L).takeIf { it > 0L }
                    val directId = root.optString("format_id").takeIf { it.isNotBlank() }
                    links.add(
                        MediaLink(
                            quality = root.optString("resolution").ifBlank { "Best Quality" },
                            extension = ext,
                            sizeBytes = directSize,
                            thumbnail = thumbnail,
                            urls = listOf(
                                MediaUrl(
                                    url = directUrl,
                                    extension = if (isHls) "m3u8" else ext,
                                    request = buildJsonHeaders(null, rootHeaders, null, rootCookies, isTikTok),
                                    formatId = directId
                                )
                            ),
                            formatId = directId,
                            vcodec = normalizeVideoCodec(root.optString("vcodec")),
                            acodec = normalizeAudioCodec(root.optString("acodec"))
                        )
                    )
                }
            }

            if (links.isEmpty()) return null

            val siteName = extractorKey.ifBlank { fallbackHost }
            val title = root.optString("title").ifBlank { fallbackHost }
            val uploader = root.optString("uploader").ifBlank { root.optString("channel") }
            val subtitles = parseSubtitlesFromJson(root, preferredSubtitleLang)

            return DownloadInfoModel(
                title = title,
                site = siteName,
                url = webpageUrl,
                username = uploader,
                thumbnail = thumbnail,
                links = links,
                subtitles = subtitles,
                durationSec = durationSec
            )
        }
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

            // 5b. Dedicated TikTok fallback when yt-dlp webpage extraction is blocked by anti-bot
            if (isTikTokUrl(url)) {
                val tikWm = extractTikTokViaTikWm(url)
                if (tikWm != null && tikWm.links.isNotEmpty()) {
                    return@withContext Result.success(tikWm)
                }
            }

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
            val preferredLang = UniDownApp.instance.prefs.preferredSubtitleLang.value
            parseSubtitlesFromJson(root, preferredLang)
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
                addOption("--skip-download")
                addOption("--dump-single-json")
                addOption("--no-warnings")
                if (isTikTokUrl(targetUrl)) {
                    addOption("--extractor-args", "tiktok:api_hostname=api22-normal-c-useast2a.tiktokv.com")
                }
                if (ephemeralCookieFile != null) {
                    addOption("--cookies", ephemeralCookieFile.absolutePath)
                }
            }
            val response = YoutubeDL.getInstance().execute(request, null)
            val rawOut = response.out.orEmpty().trim()
            val jsonStart = rawOut.indexOf('{')
            if (jsonStart < 0) {
                return Result.failure(IllegalStateException("No streams returned for URL"))
            }
            val root = org.json.JSONObject(rawOut.substring(jsonStart))
            val preferHighCodec = runCatching { UniDownApp.instance.prefs.preferredVideoCodec.value == "HIGH" }.getOrDefault(false)
            val preferredSubLang = runCatching { UniDownApp.instance.prefs.preferredSubtitleLang.value }.getOrDefault("en")
            val mapped = parseYtDlpJson(
                root = root,
                originalUrl = targetUrl,
                fallbackHost = fallbackHost,
                preferHighCodec = preferHighCodec,
                preferredSubtitleLang = preferredSubLang
            )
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
                lower.contains("private")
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

    private fun extractTikTokViaTikWm(targetUrl: String): DownloadInfoModel? {
        return try {
            val form = FormBody.Builder()
                .add("url", targetUrl)
                .add("hd", "1")
                .build()
            val req = Request.Builder()
                .url("https://www.tikwm.com/api/")
                .post(form)
                .header("User-Agent", UA)
                .header("Accept", "application/json, text/plain, */*")
                .header("Referer", "https://www.tikwm.com/")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string()?.trim().orEmpty()
                if (!body.startsWith("{")) return null
                parseTikWmJson(org.json.JSONObject(body), targetUrl)
            }
        } catch (_: Throwable) {
            null
        }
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
