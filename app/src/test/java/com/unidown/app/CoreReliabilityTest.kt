package com.unidown.app

import com.unidown.app.data.model.MediaLink
import com.unidown.app.engine.downloader.DownloadService
import com.unidown.app.engine.ffmpeg.FFmpegMuxer
import com.unidown.app.engine.security.VaultCryptoHelper
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CoreReliabilityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun selectPreferredLink_respectsQualityAndAudioPreference() {
        val links = listOf(
            MediaLink(quality = "1080p", extension = "mp4"),
            MediaLink(quality = "720p", extension = "mp4"),
            MediaLink(quality = "Audio M4A (128 kbps)", extension = "m4a")
        )
        assertEquals("1080p", DownloadService.selectPreferredLink(links, "BEST")?.quality)
        assertEquals("720p", DownloadService.selectPreferredLink(links, "720")?.quality)
        assertEquals("m4a", DownloadService.selectPreferredLink(links, "AUDIO")?.extension)
        assertEquals("1080p", DownloadService.selectPreferredLink(links, "480")?.quality)
    }

    @Test
    fun vaultCryptoHelper_displayNameStripsUvaultSuffix() {
        val plain = File("/tmp/clip.mp4")
        val enc = File("/tmp/clip.mp4.uvault")
        assertFalse(VaultCryptoHelper.isEncryptedVaultFile(plain))
        assertTrue(VaultCryptoHelper.isEncryptedVaultFile(enc))
        assertEquals("clip.mp4", VaultCryptoHelper.displayName(enc))
        assertEquals("clip.mp4", VaultCryptoHelper.displayName(plain))
    }

    @Test
    fun downloadService_uniqueFileAndSanitizePreventCollisions() {
        val dir = tempFolder.newFolder("dl")
        File(dir, "video.mp4").writeText("a")
        val unique = DownloadService.uniqueFile(dir, "video.mp4")
        assertEquals("video_(1).mp4", unique.name)

        val cleaned = DownloadService.sanitizeFileName("foo/bar:baz*qux?\n")
        assertFalse(cleaned.contains("/"))
        assertFalse(cleaned.contains(":"))
        assertFalse(cleaned.contains("*"))
    }

    @Test
    fun ffmpegMuxer_formatCommandTemplateResolvesTokens() {
        val dir = tempFolder.newFolder("mux")
        val (cmd, outPath) = FFmpegMuxer.formatCommandTemplate(
            dir,
            "-i Array(0:1, -i ) -c copy Name(out.mp4)",
            listOf("/tmp/v.mp4", "/tmp/a.m4a")
        )
        assertTrue(cmd.contains("\"/tmp/v.mp4\""))
        assertTrue(cmd.contains("\"/tmp/a.m4a\""))
        assertTrue(outPath.endsWith(".mp4"))
    }

    @Test
    fun shareSheet_parseTimestampToSecHandlesSecondsMinutesHours() {
        assertEquals(45.0, com.unidown.app.ui.share.ShareSheetActivity.parseTimestampToSec("45")!!, 0.001)
        assertEquals(95.0, com.unidown.app.ui.share.ShareSheetActivity.parseTimestampToSec("1:35")!!, 0.001)
        assertEquals(3665.5, com.unidown.app.ui.share.ShareSheetActivity.parseTimestampToSec("1:01:05.5")!!, 0.001)
        assertNull(com.unidown.app.ui.share.ShareSheetActivity.parseTimestampToSec(""))
        assertNull(com.unidown.app.ui.share.ShareSheetActivity.parseTimestampToSec("abc"))
    }

    @Test
    fun sponsorBlockHelper_extractsIdAndInvertsKeepRanges() {
        assertEquals(
            "dQw4w9WgXcQ",
            com.unidown.app.engine.extractor.SponsorBlockHelper.extractYouTubeId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=5s")
        )
        assertEquals(
            "jNQXAC9IVRw",
            com.unidown.app.engine.extractor.SponsorBlockHelper.extractYouTubeId("https://youtu.be/jNQXAC9IVRw")
        )
        val keeps = com.unidown.app.engine.extractor.SponsorBlockHelper.invertToKeepRanges(
            listOf(10.0 to 25.0, 22.0 to 30.0, 50.0 to 60.0),
            totalDurationSec = 90.0
        )
        assertEquals(listOf(0.0 to 10.0, 30.0 to 50.0, 60.0 to 90.0), keeps)
    }

    @Test
    fun urlSanitizer_stripsTrackingButKeepsMediaParams() {
        val yt = com.unidown.app.engine.extractor.UrlSanitizer.cleanUrl(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ&si=abc123&utm_source=share&t=42"
        )
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42", yt)

        val ig = com.unidown.app.engine.extractor.UrlSanitizer.cleanUrl(
            "https://www.instagram.com/reel/CxYz1234567/?igsh=xyz999"
        )
        assertEquals("https://www.instagram.com/reel/CxYz1234567/", ig)
    }

    @Test
    fun downloadService_formatFileNameRendersTemplates() {
        val name = DownloadService.formatFileName(
            template = "{title} [{uploader}] ({quality})",
            title = "Demo Video",
            uploader = "Alice",
            quality = "1080p",
            site = "YouTube"
        )
        assertEquals("Demo Video [Alice] (1080p)", name)
    }

    @Test
    fun downloadService_scheduleWindowHandlesOvernightWrap() {
        assertTrue(DownloadService.isWithinScheduleWindow(2, 1, 6))
        assertFalse(DownloadService.isWithinScheduleWindow(14, 1, 6))
        assertTrue(DownloadService.isWithinScheduleWindow(23, 22, 5))
        assertTrue(DownloadService.isWithinScheduleWindow(3, 22, 5))
        assertFalse(DownloadService.isWithinScheduleWindow(12, 22, 5))
    }
}
