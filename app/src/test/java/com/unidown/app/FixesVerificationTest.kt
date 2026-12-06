package com.unidown.app

import com.unidown.app.engine.downloader.ChunkedDownloader
import com.unidown.app.engine.downloader.HttpStatusException
import com.unidown.app.engine.extractor.MediaExtractorEngine
import com.unidown.app.engine.ffmpeg.FFmpegMuxer
import com.unidown.app.engine.instagram.IgUrlKind
import com.unidown.app.engine.instagram.InstagramExtractor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.math.BigInteger
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class FixesVerificationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun chunkedDownloader_rejects200OnSliceAndFallsBackToSequential() = runBlocking {
        val payload = ByteArray(1_500_000) { idx -> (idx % 251).toByte() }
        val server = ServerSocket(0)
        val port = server.localPort
        val serverThread = thread(isDaemon = true) {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    sock.use { s ->
                        val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                        val reqLine = reader.readLine() ?: return@use
                        var rangeHeader: String? = null
                        while (true) {
                            val h = reader.readLine() ?: break
                            if (h.isEmpty()) break
                            if (h.startsWith("Range:", ignoreCase = true)) {
                                rangeHeader = h.substringAfter(":").trim()
                            }
                        }
                        val out = s.getOutputStream()
                        if (reqLine.startsWith("HEAD")) {
                            val hdr = "HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nAccept-Ranges: bytes\r\nConnection: close\r\n\r\n"
                            out.write(hdr.toByteArray())
                        } else if (rangeHeader == "bytes=0-0") {
                            val hdr = "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes 0-0/${payload.size}\r\nContent-Length: 1\r\nConnection: close\r\n\r\n"
                            out.write(hdr.toByteArray())
                            out.write(payload, 0, 1)
                        } else {
                            // Intentionally ignore Range on slices and return 200 OK
                            val hdr = "HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
                            out.write(hdr.toByteArray())
                            out.write(payload)
                        }
                        out.flush()
                    }
                }
            }
        }

        try {
            val dest = File(tempFolder.root, "fallback.bin")
            val res = ChunkedDownloader().downloadFile(
                url = "http://127.0.0.1:$port/file.bin",
                headers = emptyMap(),
                destFile = dest,
                isCancelled = { false },
                parallelChunks = 4
            ) { _, _, _, _ -> }
            assertTrue("Expected downloadFile to succeed via sequential fallback: ${res.exceptionOrNull()}", res.isSuccess)
            assertArrayEquals(payload, dest.readBytes())
        } finally {
            server.close()
            serverThread.interrupt()
        }
    }

    @Test
    fun chunkedDownloader_sequentialRetriesAfterTransientDrop() = runBlocking {
        val payload = ByteArray(16_384) { idx -> (idx % 199).toByte() }
        val getCount = AtomicInteger(0)
        val server = ServerSocket(0)
        val port = server.localPort
        val serverThread = thread(isDaemon = true) {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    sock.use { s ->
                        val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                        val reqLine = reader.readLine() ?: return@use
                        while (true) {
                            val h = reader.readLine() ?: break
                            if (h.isEmpty()) break
                        }
                        val out = s.getOutputStream()
                        if (reqLine.startsWith("HEAD")) {
                            val hdr = "HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
                            out.write(hdr.toByteArray())
                        } else if (getCount.incrementAndGet() <= 2) {
                            // Fail first GET attempts (probe 0-0 + first sequential attempt)
                            val hdr = "HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                            out.write(hdr.toByteArray())
                        } else {
                            val hdr = "HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
                            out.write(hdr.toByteArray())
                            out.write(payload)
                        }
                        out.flush()
                    }
                }
            }
        }

        try {
            val dest = File(tempFolder.root, "retry.bin")
            val res = ChunkedDownloader().downloadFile(
                url = "http://127.0.0.1:$port/retry.bin",
                headers = emptyMap(),
                destFile = dest,
                isCancelled = { false }
            ) { _, _, _, _ -> }
            assertTrue("Expected sequential retry to succeed: ${res.exceptionOrNull()}", res.isSuccess)
            assertArrayEquals(payload, dest.readBytes())
        } finally {
            server.close()
            serverThread.interrupt()
        }
    }

    @Test
    fun ffmpegMuxer_atempoChainAndSafeArgWorkAcrossAllSpeeds() {
        assertEquals("atempo=0.5,atempo=0.5000", FFmpegMuxer.buildAtempoChain(0.25f))
        assertEquals("atempo=2.0,atempo=2.0000", FFmpegMuxer.buildAtempoChain(4.0f))
        assertEquals("atempo=1.5000", FFmpegMuxer.buildAtempoChain(1.5f))
        assertEquals("ab", FFmpegMuxer.safeArg("a\"b\r\n"))
    }

    @Test
    fun instagramExtractor_preservesPrivate39CharShortcodeAndBigIntegerMediaId() {
        val code39 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklm"
        assertEquals(39, code39.length)
        val parsed = InstagramExtractor.parseInput("https://www.instagram.com/p/$code39/")
        assertNotNull(parsed)
        assertEquals(IgUrlKind.POST, parsed!!.kind)
        assertEquals(code39, parsed.shortCode)

        // '_' is index 63 in URL-safe base64 -> 64^11 - 1 (> Long.MAX_VALUE)
        val max11 = "___________"
        val expected = BigInteger.valueOf(64).pow(11).subtract(BigInteger.ONE).toString()
        assertEquals(expected, InstagramExtractor.shortcodeToMediaId(max11))
    }

    @Test
    fun parseYtDlpJson_extractsTikTokCookiesRefererAndPrefersNoWatermark() {
        val json = org.json.JSONObject(
            """
            {
              "extractor_key": "TikTok",
              "webpage_url": "https://www.tiktok.com/@creator/video/123456789",
              "title": "Sample TikTok Clip",
              "uploader": "creator",
              "duration": 27.0,
              "thumbnail": "https://p16.tiktokcdn.com/thumb.jpg",
              "cookies": "tt_chain_token=abc123; ttwid=xyz789",
              "http_headers": {
                "User-Agent": "Mozilla/5.0"
              },
              "subtitles": {
                "en": [
                  { "ext": "vtt", "url": "https://v16.tiktokcdn.com/sub.vtt" }
                ]
              },
              "formats": [
                {
                  "format_id": "download_addr-0",
                  "format_note": "watermark",
                  "url": "https://v16.tiktokcdn.com/watermarked.mp4",
                  "ext": "mp4",
                  "height": 1080,
                  "vcodec": "h264",
                  "acodec": "aac",
                  "filesize": 2000000
                },
                {
                  "format_id": "h264_1080p_0",
                  "format_note": "Direct",
                  "url": "https://v16.tiktokcdn.com/clean.mp4?tk=tt_chain_token",
                  "ext": "mp4",
                  "height": 1080,
                  "vcodec": "avc1.640028",
                  "acodec": "mp4a.40.2",
                  "fps": 60,
                  "filesize": 2500000
                }
              ]
            }
            """.trimIndent()
        )

        val info = MediaExtractorEngine.parseYtDlpJson(
            root = json,
            originalUrl = "https://www.tiktok.com/@creator/video/123456789",
            fallbackHost = "www.tiktok.com"
        )
        assertNotNull(info)
        info!!
        assertEquals(27L, info.durationSec)
        assertEquals("creator", info.username)
        assertEquals(1, info.subtitles.size)
        assertEquals("en", info.subtitles[0].lang)

        val topVideo = info.links.first()
        assertEquals("h264_1080p_0", topVideo.formatId)
        assertEquals(false, topVideo.hasWatermark)
        assertEquals("H.264", topVideo.vcodec)
        assertEquals("AAC", topVideo.acodec)
        val headers = topVideo.urls.first().request?.headers
        assertNotNull(headers)
        assertEquals("tt_chain_token=abc123; ttwid=xyz789", headers!!["Cookie"])
        assertEquals("https://www.tiktok.com/", headers["Referer"])
    }

    @Test
    fun chunkedDownloader_parallelSliceShortCircuitsOn403() = runBlocking {
        val totalSize = 2_000_000
        val sliceHits = AtomicInteger(0)
        val server = ServerSocket(0)
        val port = server.localPort
        val serverThread = thread(isDaemon = true) {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    sock.use { s ->
                        val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                        val reqLine = reader.readLine() ?: return@use
                        var rangeHeader: String? = null
                        while (true) {
                            val h = reader.readLine() ?: break
                            if (h.isEmpty()) break
                            if (h.startsWith("Range:", ignoreCase = true)) {
                                rangeHeader = h.substringAfter(":").trim()
                            }
                        }
                        val out = s.getOutputStream()
                        if (reqLine.startsWith("HEAD")) {
                            out.write("HTTP/1.1 200 OK\r\nContent-Length: $totalSize\r\nAccept-Ranges: bytes\r\nConnection: close\r\n\r\n".toByteArray())
                        } else if (rangeHeader == "bytes=0-0") {
                            out.write("HTTP/1.1 206 Partial Content\r\nContent-Range: bytes 0-0/$totalSize\r\nContent-Length: 1\r\nConnection: close\r\n\r\n".toByteArray())
                            out.write(byteArrayOf(0))
                        } else {
                            sliceHits.incrementAndGet()
                            out.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                        }
                        out.flush()
                    }
                }
            }
        }

        try {
            val dest = File(tempFolder.root, "forbidden.bin")
            val res = ChunkedDownloader().downloadFile(
                url = "http://127.0.0.1:$port/forbidden.mp4",
                headers = emptyMap(),
                destFile = dest,
                isCancelled = { false },
                parallelChunks = 3
            ) { _, _, _, _ -> }
            assertTrue("Expected failure on 403", res.isFailure)
            val err = res.exceptionOrNull()
            assertTrue("Expected HttpStatusException(403), got $err", err is HttpStatusException && err.code == 403)
            assertTrue("Expected at most 3 slice hits (no retries), got ${sliceHits.get()}", sliceHits.get() <= 3)
        } finally {
            server.close()
            serverThread.interrupt()
        }
    }

    @Test
    fun parseTikWmJson_extractsHdNoWatermarkAudioAndSlideshow() {
        val videoJson = org.json.JSONObject(
            """
            {
              "code": 0,
              "msg": "success",
              "data": {
                "id": "7632284795636026646",
                "title": "Test TikTok Video",
                "duration": 18,
                "cover": "/video/cover/123.jpg",
                "hdplay": "https://www.tikwm.com/video/media/hdplay/123.mp4",
                "play": "/video/media/play/123.mp4",
                "wmplay": "https://www.tikwm.com/video/media/wmplay/123.mp4",
                "hd_size": 5400000,
                "size": 2100000,
                "wm_size": 2300000,
                "music": "https://www.tikwm.com/video/media/music/123.mp3",
                "author": {
                  "unique_id": "testuser",
                  "nickname": "Test User"
                }
              }
            }
            """.trimIndent()
        )
        val videoInfo = MediaExtractorEngine.parseTikWmJson(
            videoJson,
            "https://www.tiktok.com/@testuser/video/7632284795636026646"
        )
        assertNotNull(videoInfo)
        videoInfo!!
        assertEquals("TikTok", videoInfo.site)
        assertEquals("@testuser", videoInfo.username)
        assertEquals(18L, videoInfo.durationSec)
        assertEquals("https://www.tikwm.com/video/cover/123.jpg", videoInfo.thumbnail)
        assertEquals(4, videoInfo.links.size)
        assertEquals("HD 1080p", videoInfo.links[0].quality)
        assertEquals(false, videoInfo.links[0].hasWatermark)
        assertEquals("https://www.tikwm.com/video/media/play/123.mp4", videoInfo.links[1].urls.first().url)
        assertEquals(true, videoInfo.links[2].hasWatermark)
        assertTrue(videoInfo.links[3].isAudioOnly)

        val photoJson = org.json.JSONObject(
            """
            {
              "code": 0,
              "data": {
                "id": "999",
                "title": "Photo Carousel",
                "images": [
                  "https://p16.tiktokcdn.com/img1.jpg",
                  "https://p16.tiktokcdn.com/img2.jpg"
                ],
                "music": "https://www.tikwm.com/video/media/music/999.mp3"
              }
            }
            """.trimIndent()
        )
        val photoInfo = MediaExtractorEngine.parseTikWmJson(photoJson, "https://www.tiktok.com/@a/photo/999")
        assertNotNull(photoInfo)
        assertEquals(2, photoInfo!!.links.count { it.extension == "jpg" })
        assertTrue(photoInfo.links.any { it.isAudioOnly })
    }
}
