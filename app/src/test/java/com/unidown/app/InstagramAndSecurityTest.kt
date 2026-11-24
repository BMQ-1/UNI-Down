package com.unidown.app

import com.unidown.app.engine.instagram.IgUrlKind
import com.unidown.app.engine.instagram.InstagramExtractor
import com.unidown.app.engine.security.SecurityPrivacyHelper
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File

class InstagramAndSecurityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun parseInstagramInputs_coversPostsStoriesHighlightsProfiles() {
        val reel = InstagramExtractor.parseInput("https://www.instagram.com/reel/CxYz1234567/?igsh=abc")
        assertNotNull(reel)
        assertEquals(IgUrlKind.POST, reel!!.kind)
        assertEquals("reel", reel.postType)
        assertEquals("CxYz1234567", reel.shortCode)

        val storySingle = InstagramExtractor.parseInput("https://www.instagram.com/stories/alice.dev/3512345678901234/?r=1")
        assertNotNull(storySingle)
        assertEquals(IgUrlKind.STORY, storySingle!!.kind)
        assertEquals("alice.dev", storySingle.username)
        assertEquals("3512345678901234", storySingle.storyPk)

        val storyTray = InstagramExtractor.parseInput("https://www.instagram.com/stories/alice.dev/")
        assertNotNull(storyTray)
        assertEquals(IgUrlKind.STORY, storyTray!!.kind)
        assertEquals("alice.dev", storyTray.username)
        assertNull(storyTray.storyPk)

        val highlight = InstagramExtractor.parseInput("https://www.instagram.com/stories/highlights/17981234567890123/")
        assertNotNull(highlight)
        assertEquals(IgUrlKind.STORY_HIGHLIGHT, highlight!!.kind)
        assertEquals("17981234567890123", highlight.storyPk)

        val shareQueryStory = InstagramExtractor.parseInput("https://www.instagram.com/s/aGlnaGxpZ2h0?story_media_id=34567890123_999")
        assertNotNull(shareQueryStory)
        assertEquals(IgUrlKind.STORY, shareQueryStory!!.kind)
        assertEquals("34567890123", shareQueryStory.storyPk)

        val handle = InstagramExtractor.parseInput("@natgeo")
        assertNotNull(handle)
        assertEquals(IgUrlKind.PROFILE, handle!!.kind)
        assertEquals("natgeo", handle.username)

        // Reserved routes must not parse as profiles
        assertNull(InstagramExtractor.parseInput("https://www.instagram.com/explore/"))
    }

    @Test
    fun shortcodeToMediaId_decodesKnownShortcode() {
        // Shortcode "B" -> index 1; "BA" -> 64
        assertEquals("1", InstagramExtractor.shortcodeToMediaId("B"))
        assertEquals("64", InstagramExtractor.shortcodeToMediaId("BA"))
        assertNull(InstagramExtractor.shortcodeToMediaId("bad!char"))
    }

    @Test
    fun storyExtractors_parseSsrHtmlAndReelsApiJson() {
        val html = """
            <html><body>
            <script type="application/json" data-sjs>{"require":[["x",{"xdt_api__v1__feed__reels_media":{"reels_media":[{"items":[{"pk":"9001","video_versions":[{"url":"https://cdn.example/s1.mp4","width":1080,"height":1920}]},{"pk":"9002","image_versions2":{"candidates":[{"url":"https://cdn.example/s2.jpg","width":1080,"height":1920}]}}]}]}}]]}</script>
            </body></html>
        """.trimIndent()
        val ssrItems = InstagramExtractor.findReelsMediaItemsInHtml(html)
        assertEquals(2, ssrItems.size)
        assertEquals("9001", ssrItems[0].optString("pk"))
        assertEquals("9002", ssrItems[1].optString("pk"))

        val apiJson = JSONObject(
            """{"reels":{"highlight:1798":{"items":[{"pk":"7001","video_versions":[{"url":"https://cdn.example/h1.mp4","width":720,"height":1280}]}]}}}"""
        )
        val apiItems = InstagramExtractor.parseReelsMediaApiItems(apiJson, "highlight:1798")
        assertEquals(1, apiItems.size)
        assertEquals("7001", apiItems[0].optString("pk"))
    }

    @Test
    fun securityHelpers_blockTraversalAndStripExif() {
        assertNull(SecurityPrivacyHelper.isValidSingleSegmentName("../secret"))
        assertNull(SecurityPrivacyHelper.isValidSingleSegmentName("a/b"))
        assertNull(SecurityPrivacyHelper.isValidSingleSegmentName(".."))
        assertEquals("My_Folder", SecurityPrivacyHelper.isValidSingleSegmentName(" My_Folder "))

        val dest = tempFolder.newFolder("extract")
        val inside = File(dest, "sub/video.mp4")
        val siblingAttack = File(tempFolder.root, "extract_evil/pwned.txt")
        assertTrue(SecurityPrivacyHelper.isInsideDirectory(inside, dest))
        assertFalse(SecurityPrivacyHelper.isInsideDirectory(siblingAttack, dest))

        // Build minimal synthetic JPEG with APP1 EXIF segment (0xFF 0xE1) + SOS (0xFF 0xDA) + EOI
        val jpegBytes = ByteArrayOutputStream().apply {
            // SOI
            write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
            // APP1 segment: FF E1 len(0x0008) "EXIF\0\0"
            write(byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0x00, 0x08))
            write("EXIF\u0000\u0000".toByteArray(Charsets.US_ASCII))
            // SOS + payload + EOI
            write(byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0x01, 0x02, 0xFF.toByte(), 0xD9.toByte()))
        }.toByteArray()

        val jpg = File(dest, "photo.jpg").apply { writeBytes(jpegBytes) }
        assertTrue(SecurityPrivacyHelper.stripJpegMetadata(jpg))
        val cleaned = jpg.readBytes()
        assertFalse(cleaned.decodeToString().contains("EXIF"))
        assertEquals(0xFF, cleaned[0].toInt() and 0xFF)
        assertEquals(0xD8, cleaned[1].toInt() and 0xFF)
        assertEquals(0xDA, cleaned[3].toInt() and 0xFF)
    }
}
