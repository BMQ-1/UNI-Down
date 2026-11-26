package com.unidown.app

import com.unidown.app.engine.downloader.ChunkedDownloader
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
}
