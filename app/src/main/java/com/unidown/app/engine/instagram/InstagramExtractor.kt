package com.unidown.app.engine.instagram

import android.content.Context
import com.unidown.app.data.model.DownloadInfoModel
import com.unidown.app.data.model.MediaLink
import com.unidown.app.data.model.MediaUrl
import com.unidown.app.data.model.UrlRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

class InstagramLoginRequiredException(message: String) : IllegalStateException(message)

enum class IgMediaType { PHOTO, VIDEO, CAROUSEL }

data class IgMediaItem(
    val url: String,
    val isVideo: Boolean,
    val thumbnailUrl: String?,
    val width: Int,
    val height: Int,
    val baseName: String,
    val username: String?,
    val caption: String?,
    val song: String?
)

data class IgProfilePost(
    val shortCode: String,
    val mediaType: IgMediaType,
    val takenAtSec: Long,
    val caption: String,
    val thumbnailUrl: String?,
    val carouselCount: Int
)

data class IgProfilePage(
    val username: String,
    val posts: List<IgProfilePost>,
    val nextCursor: String?,
    val avatarUrl: String?
)

enum class IgUrlKind { POST, STORY, STORY_HIGHLIGHT, PROFILE }

data class IgParsedInput(
    val kind: IgUrlKind,
    val postType: String? = null,
    val shortCode: String? = null,
    val username: String? = null,
    val storyPk: String? = null
)

/**
 * Clean-room native Instagram extraction engine modeled on InstaDownload 3.1.0-stories (`yn0` & `a30`).
 * - Public posts, reels, TV, carousels: scraped via `data-sjs` JSON blocks without login.
 * - Private posts & media fallback: `/api/v1/media/<pk>/info/` using saved `IgSession` cookies.
 * - Stories & active user story trays: `stories/<user>/?r=1` (`xdt_api__v1__feed__reels_media`) + `/api/v1/media/<pk>/info/`.
 * - Profiles: avatar lookup + self-healing `PolarisLoggedOutDesktopWWWProfilePostsTabContentQuery_connection` GraphQL pagination.
 */
class InstagramExtractor(private val context: Context) {

    private val sessionStore = InstagramSessionStore(context)
    private val appPrefs = context.applicationContext.getSharedPreferences("unidown_ig_cache", Context.MODE_PRIVATE)

    private val cookieStore = ConcurrentHashMap<String, MutableList<Cookie>>()
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .cookieJar(object : CookieJar {
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                val host = url.host.lowercase(Locale.ROOT)
                if (host != "instagram.com" && !host.endsWith(".instagram.com")) return
                val list = cookieStore.getOrPut(host) { mutableListOf() }
                synchronized(list) {
                    cookies.forEach { c ->
                        list.removeAll { it.name == c.name }
                        list.add(c)
                    }
                }
            }

            override fun loadForRequest(url: HttpUrl): List<Cookie> {
                val host = url.host.lowercase(Locale.ROOT)
                if (host != "instagram.com" && !host.endsWith(".instagram.com")) return emptyList()
                val list = cookieStore[host] ?: return emptyList()
                return synchronized(list) { list.toList() }
            }
        })
        .build()

    @Volatile
    private var cachedLsd: String? = null
    private val cachedUserIds = ConcurrentHashMap<String, String>()
    private val cachedAvatars = ConcurrentHashMap<String, String>()

    companion object {
        private const val IG_APP_ID = "936619743392459"
        private const val ASBD_ID = "359341"
        private const val GOOGLEBOT_UA = "Googlebot/2.1 (+http://www.google.com/bot.html)"
        private const val FIREFOX_UA = "Mozilla/5.0 (X11; Linux x86_64; rv:157.0) Gecko/20100101 Firefox/157.0"
        private const val SAFARI_MOBILE_UA =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"
        private const val BASE64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

        private val POST_PATTERN = Pattern.compile("(?:instagram\\.com|instagr\\.am)/(reel|reels|p|tv)/([A-Za-z0-9_-]+)")
        private val HIGHLIGHT_PATTERN = Pattern.compile("(?:instagram\\.com|instagr\\.am)/stories/highlights/([0-9]+)")
        private val STORY_PATTERN = Pattern.compile("(?:instagram\\.com|instagr\\.am)/stories/([A-Za-z0-9._]+)(?:/([0-9]+))?")
        private val STORY_MEDIA_QUERY_PATTERN = Pattern.compile("[?&]story_media_id=([0-9]+)")
        private val PROFILE_PATTERN = Pattern.compile("^https?://(?:www\\.)?(?:instagram\\.com|instagr\\.am)/([A-Za-z0-9_.]+)/?(?:[?#].*)?$")
        private val RESERVED_PATHS = setOf(
            "p", "reel", "reels", "tv", "stories", "explore", "accounts",
            "direct", "about", "developer", "legal", "privacy", "graphql",
            "web", "download", "emails", "topics"
        )
        private val DATA_SJS_PATTERN = Pattern.compile("<script\\b[^>]*\\bdata-sjs[^>]*>(\\{.+?\\})</script>", Pattern.DOTALL)
        private val DIM_IN_URL_PATTERN = Pattern.compile("_[ps](\\d+)x(\\d+)")
        private val CROP_STP_PATTERN = Pattern.compile("stp=c\\d")

        fun isInstagramInput(rawInput: String): Boolean {
            val trimmed = rawInput.trim()
            if (trimmed.startsWith("@") && trimmed.length > 1) return true
            return trimmed.contains("instagram.com", ignoreCase = true) ||
                trimmed.contains("instagr.am", ignoreCase = true)
        }

        fun parseInput(rawInput: String): IgParsedInput? {
            val trimmed = rawInput.trim()
            if (trimmed.startsWith("@") && trimmed.length > 1) {
                val handle = trimmed.removePrefix("@").trim().takeIf { it.matches(Regex("[A-Za-z0-9_.]+")) }
                if (handle != null && handle.lowercase(Locale.ROOT) !in RESERVED_PATHS) {
                    return IgParsedInput(kind = IgUrlKind.PROFILE, username = handle)
                }
            }

            val normalized = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed else "https://$trimmed"

            val highlightMatcher = HIGHLIGHT_PATTERN.matcher(normalized)
            if (highlightMatcher.find()) {
                val hid = highlightMatcher.group(1)
                if (!hid.isNullOrBlank()) {
                    return IgParsedInput(kind = IgUrlKind.STORY_HIGHLIGHT, storyPk = hid)
                }
            }

            val storyMatcher = STORY_PATTERN.matcher(normalized)
            if (storyMatcher.find()) {
                val user = storyMatcher.group(1)
                val pk = storyMatcher.group(2)
                if (!user.isNullOrBlank() && !user.equals("highlights", ignoreCase = true)) {
                    return IgParsedInput(kind = IgUrlKind.STORY, username = user, storyPk = pk)
                }
            }

            val queryStoryMatcher = STORY_MEDIA_QUERY_PATTERN.matcher(normalized)
            if (queryStoryMatcher.find()) {
                val pk = queryStoryMatcher.group(1)
                if (!pk.isNullOrBlank()) {
                    return IgParsedInput(kind = IgUrlKind.STORY, username = "story", storyPk = pk)
                }
            }

            val postMatcher = POST_PATTERN.matcher(normalized)
            if (postMatcher.find()) {
                val postType = postMatcher.group(1)
                val code = postMatcher.group(2)?.take(11)
                if (!postType.isNullOrBlank() && !code.isNullOrBlank()) {
                    return IgParsedInput(kind = IgUrlKind.POST, postType = postType, shortCode = code)
                }
            }

            val profileMatcher = PROFILE_PATTERN.matcher(normalized)
            if (profileMatcher.matches()) {
                val username = profileMatcher.group(1)
                if (!username.isNullOrBlank() && username.lowercase(Locale.ROOT) !in RESERVED_PATHS) {
                    return IgParsedInput(kind = IgUrlKind.PROFILE, username = username)
                }
            }

            return null
        }

        fun shortcodeToMediaId(shortCode: String): String? {
            var id = 0L
            for (ch in shortCode) {
                val idx = BASE64_ALPHABET.indexOf(ch)
                if (idx < 0) return null
                id = id * 64L + idx
            }
            return id.toString()
        }

        internal fun findReelsMediaItemsInHtml(html: String): List<JSONObject> {
            val matcher = DATA_SJS_PATTERN.matcher(html)
            while (matcher.find()) {
                val jsonText = matcher.group(1) ?: continue
                if (!jsonText.contains("xdt_api__v1__feed__reels_media")) continue
                val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: continue
                val reelsObj = findReelsMediaNodeStatic(root) as? JSONObject ?: continue
                val reelsMediaArr = reelsObj.optJSONArray("reels_media") ?: continue
                val firstReel = reelsMediaArr.optJSONObject(0) ?: continue
                val items = firstReel.optJSONArray("items") ?: continue
                val parsed = (0 until items.length()).mapNotNull { items.optJSONObject(it) }
                if (parsed.isNotEmpty()) return parsed
            }
            return emptyList()
        }

        internal fun parseReelsMediaApiItems(json: JSONObject, reelId: String): List<JSONObject> {
            val fromArr = json.optJSONArray("reels_media")?.optJSONObject(0)?.optJSONArray("items")
            if (fromArr != null && fromArr.length() > 0) {
                return (0 until fromArr.length()).mapNotNull { fromArr.optJSONObject(it) }
            }
            val reelsMap = json.optJSONObject("reels") ?: return emptyList()
            val reelObj = reelsMap.optJSONObject(reelId) ?: run {
                val firstKey = reelsMap.keys().asSequence().firstOrNull()
                if (firstKey != null) reelsMap.optJSONObject(firstKey) else null
            } ?: return emptyList()
            val items = reelObj.optJSONArray("items") ?: return emptyList()
            return (0 until items.length()).mapNotNull { items.optJSONObject(it) }
        }

        private fun findReelsMediaNodeStatic(node: Any?): Any? {
            when (node) {
                is JSONObject -> {
                    if (node.has("xdt_api__v1__feed__reels_media")) {
                        return node.opt("xdt_api__v1__feed__reels_media")
                    }
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val found = findReelsMediaNodeStatic(node.opt(keys.next()))
                        if (found != null) return found
                    }
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) {
                        val found = findReelsMediaNodeStatic(node.opt(i))
                        if (found != null) return found
                    }
                }
            }
            return null
        }
    }

    private fun igDownloadHeaders(): UrlRequest = UrlRequest(
        headers = mapOf(
            "User-Agent" to SAFARI_MOBILE_UA,
            "Referer" to "https://www.instagram.com/"
        )
    )

    suspend fun extractAsDownloadInfo(
        rawInput: String,
        targetHeight: Int = 2160,
        fetchAllStories: Boolean = false
    ): Result<DownloadInfoModel> = withContext(Dispatchers.IO) {
        try {
            val parsed = parseInput(rawInput)
                ?: return@withContext Result.failure(IllegalArgumentException("Not a valid Instagram link or @username"))

            val items: List<IgMediaItem> = when (parsed.kind) {
                IgUrlKind.STORY -> {
                    val session = sessionStore.current()
                        ?: throw InstagramLoginRequiredException("Instagram login is required to download Stories.")
                    val user = parsed.username ?: throw IllegalStateException("Missing story username")
                    fetchStories(user, parsed.storyPk, session, fetchAllStories)
                }

                IgUrlKind.STORY_HIGHLIGHT -> {
                    val session = sessionStore.current()
                        ?: throw InstagramLoginRequiredException("Instagram login is required to download Highlights.")
                    val hid = parsed.storyPk ?: throw IllegalStateException("Missing highlight ID")
                    fetchHighlightStories(hid, session)
                }

                IgUrlKind.POST -> {
                    val type = parsed.postType ?: "p"
                    val code = parsed.shortCode ?: throw IllegalStateException("Missing post shortcode")
                    try {
                        fetchPublicPost(type, code, targetHeight)
                    } catch (pubErr: Exception) {
                        val session = sessionStore.current()
                            ?: throw IllegalStateException(
                                "Could not fetch this post publicly (${pubErr.message}). Log in to Instagram if it is private or age-restricted."
                            )
                        val mediaId = shortcodeToMediaId(code)
                            ?: throw IllegalStateException("Invalid Instagram shortcode: $code")
                        fetchMediaById(mediaId, session, targetHeight)
                    }
                }

                IgUrlKind.PROFILE -> {
                    val user = parsed.username ?: throw IllegalStateException("Missing username")
                    listOf(fetchProfileAvatar(user))
                }
            }

            if (items.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("No downloadable media returned"))
            }

            val first = items.first()
            val headerReq = igDownloadHeaders()
            val links = items.mapIndexed { idx, item ->
                val ext = if (item.isVideo) "mp4" else "jpg"
                val dim = if (item.width > 0 && item.height > 0) "${item.width}x${item.height}" else "HD"
                val label = when {
                    items.size > 1 -> "#${idx + 1} • ${if (item.isVideo) "Video" else "Photo"} ($dim)"
                    else -> "${if (item.isVideo) "Video MP4" else "Photo JPG"} ($dim)"
                }
                MediaLink(
                    quality = label,
                    extension = ext,
                    thumbnail = item.thumbnailUrl,
                    urls = listOf(MediaUrl(url = item.url, extension = ext, request = headerReq))
                )
            }

            val cleanTitle = first.baseName.ifBlank {
                parsed.username ?: parsed.shortCode ?: "Instagram_Media"
            }

            Result.success(
                DownloadInfoModel(
                    title = cleanTitle,
                    site = "Instagram",
                    url = rawInput,
                    username = first.username.orEmpty(),
                    thumbnail = first.thumbnailUrl,
                    links = links
                )
            )
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun fetchUserStoriesDirect(username: String): Result<DownloadInfoModel> =
        extractAsDownloadInfo("https://www.instagram.com/stories/$username/", fetchAllStories = true)

    suspend fun fetchPostItemsForBatch(
        shortCode: String,
        targetHeight: Int = 2160
    ): Result<List<IgMediaItem>> = withContext(Dispatchers.IO) {
        runCatching {
            try {
                fetchPublicPost("p", shortCode, targetHeight)
            } catch (e: Exception) {
                val session = sessionStore.current() ?: throw e
                val pk = shortcodeToMediaId(shortCode) ?: throw e
                fetchMediaById(pk, session, targetHeight)
            }
        }
    }

    private fun fetchPublicPost(postType: String, shortCode: String, targetHeight: Int): List<IgMediaItem> {
        val url = "https://www.instagram.com/$postType/$shortCode/"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", GOOGLEBOT_UA)
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            val html = resp.body?.string() ?: throw IllegalStateException("Empty body")
            val mediaId = shortcodeToMediaId(shortCode) ?: shortCode

            val matcher = DATA_SJS_PATTERN.matcher(html)
            while (matcher.find()) {
                val jsonText = matcher.group(1) ?: continue
                if (!jsonText.contains(mediaId)) continue
                val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: continue
                val targetObj = findMediaNode(root, mediaId) ?: continue
                val parsed = extractCarouselOrSingle(
                    obj = targetObj,
                    targetWidth = targetHeight,
                    baseName = buildSafeBaseName(targetObj, shortCode)
                )
                if (parsed.isNotEmpty()) return parsed
            }
            throw IllegalStateException("No public media found in page")
        }
    }

    private fun fetchMediaById(mediaId: String, session: IgSession, targetHeight: Int): List<IgMediaItem> {
        val req = Request.Builder()
            .url("https://www.instagram.com/api/v1/media/$mediaId/info/")
            .header("User-Agent", FIREFOX_UA)
            .header("X-IG-App-ID", IG_APP_ID)
            .header("Cookie", session.toCookieHeader())
            .build()

        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            val trimmed = body.trimStart()
            if (trimmed.startsWith("<")) {
                throw InstagramLoginRequiredException("Session rejected by Instagram — please log in again.")
            }
            val json = runCatching { JSONObject(body) }.getOrNull()
                ?: throw IllegalStateException("Media API HTTP ${resp.code}: invalid JSON")
            val items = json.optJSONArray("items")
            val first = items?.optJSONObject(0)
                ?: throw IllegalStateException(
                    "Media API HTTP ${resp.code}: ${json.optString("message").ifBlank { "no media returned" }}"
                )
            val code = first.optString("code").ifBlank { mediaId }
            val result = extractCarouselOrSingle(
                obj = first,
                targetWidth = targetHeight,
                baseName = buildSafeBaseName(first, code)
            )
            if (result.isEmpty()) throw IllegalStateException("No downloadable media items found")
            return result
        }
    }

    private fun fetchStories(
        username: String,
        targetStoryPk: String?,
        session: IgSession,
        fetchAll: Boolean
    ): List<IgMediaItem> {
        // Tier 1: Direct /api/v1/media/<pk>/info/ when user linked a single specific story and not requesting full tray
        if (!fetchAll && !targetStoryPk.isNullOrBlank() && username == "story") {
            return fetchMediaById(targetStoryPk, session, 2160)
        }

        // Tier 2: Web story tray (`stories/<user>/?r=1` -> `xdt_api__v1__feed__reels_media`)
        var trayItems = fetchStoryTrayFromWeb(username, session)

        // Tier 3: Authenticated Reels Media API (`web_profile_info` -> `userId` -> `/api/v1/feed/reels_media/?reel_ids=`)
        if (trayItems.isEmpty() && username != "story") {
            trayItems = fetchStoriesViaReelsApi(username, session)
        }

        if (trayItems.isNotEmpty()) {
            val selected = if (!fetchAll && !targetStoryPk.isNullOrBlank()) {
                trayItems.filter {
                    it.optString("pk") == targetStoryPk || it.optString("id").startsWith("${targetStoryPk}_")
                }.ifEmpty { trayItems }
            } else {
                trayItems
            }
            val parsed = mapStoryJsonItems(selected, username)
            if (parsed.isNotEmpty()) return parsed
        }

        // Tier 4: Direct media/info fallback if specific story PK was provided
        if (!targetStoryPk.isNullOrBlank()) {
            return fetchMediaById(targetStoryPk, session, 2160)
        }
        throw IllegalStateException("No active stories found for @$username")
    }

    private fun fetchHighlightStories(highlightId: String, session: IgSession): List<IgMediaItem> {
        val reelKey = "highlight:$highlightId"
        val items = fetchReelsMediaByReelId(reelKey, session)
        val parsed = mapStoryJsonItems(items, "highlight_$highlightId")
        if (parsed.isEmpty()) {
            throw IllegalStateException("No items found in Highlight $highlightId (or session expired)")
        }
        return parsed
    }

    private fun mapStoryJsonItems(items: List<JSONObject>, fallbackOwner: String): List<IgMediaItem> {
        return items.mapIndexedNotNull { idx, storyObj ->
            val owner = storyObj.optJSONObject("user")?.optString("username")?.takeIf { it.isNotBlank() }
                ?: fallbackOwner
            val userObj = storyObj.optJSONObject("user") ?: JSONObject()
            userObj.put("username", owner)
            storyObj.put("user", userObj)
            val pk = storyObj.optString("pk").ifBlank { "${idx + 1}" }
            val base = "${owner}_story_$pk"
            parseSingleMediaItem(storyObj, 2160, base, owner)
        }
    }

    private fun fetchStoryTrayFromWeb(username: String, session: IgSession): List<JSONObject> {
        val req = Request.Builder()
            .url("https://www.instagram.com/stories/$username/?r=1")
            .header("User-Agent", FIREFOX_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Sec-Fetch-Dest", "document")
            .header("Sec-Fetch-Mode", "navigate")
            .header("Cookie", session.toCookieHeader())
            .build()

        client.newCall(req).execute().use { resp ->
            val finalPath = resp.request.url.encodedPath
            if (finalPath.contains("/accounts/login") || finalPath.contains("/challenge")) {
                throw InstagramLoginRequiredException("Instagram session expired — tap Log in to Instagram again.")
            }
            val html = resp.body?.string() ?: return emptyList()
            return findReelsMediaItemsInHtml(html)
        }
    }

    private fun fetchStoriesViaReelsApi(username: String, session: IgSession): List<JSONObject> {
        val userId = cachedUserIds[username] ?: resolveUserIdWithSession(username, session) ?: return emptyList()
        cachedUserIds[username] = userId
        return fetchReelsMediaByReelId(userId, session)
    }

    private fun resolveUserIdWithSession(username: String, session: IgSession): String? {
        val req = Request.Builder()
            .url("https://www.instagram.com/api/v1/users/web_profile_info/?username=$username")
            .header("User-Agent", FIREFOX_UA)
            .header("X-IG-App-ID", IG_APP_ID)
            .header("X-CSRFToken", session.csrfToken.orEmpty())
            .header("Referer", "https://www.instagram.com/$username/")
            .header("Cookie", session.toCookieHeader())
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) {
                    throw InstagramLoginRequiredException("Instagram session rejected — please log in again.")
                }
                val raw = resp.body?.string().orEmpty()
                if (raw.trimStart().startsWith("<")) return null
                JSONObject(raw).optJSONObject("data")?.optJSONObject("user")?.optString("id")?.takeIf { it.isNotBlank() }
            }
        }.getOrElse { err ->
            if (err is InstagramLoginRequiredException) throw err
            null
        }
    }

    private fun fetchReelsMediaByReelId(reelId: String, session: IgSession): List<JSONObject> {
        val encoded = java.net.URLEncoder.encode(reelId, "UTF-8")
        val req = Request.Builder()
            .url("https://www.instagram.com/api/v1/feed/reels_media/?reel_ids=$encoded")
            .header("User-Agent", FIREFOX_UA)
            .header("X-IG-App-ID", IG_APP_ID)
            .header("X-CSRFToken", session.csrfToken.orEmpty())
            .header("Referer", "https://www.instagram.com/")
            .header("Cookie", session.toCookieHeader())
            .build()
        return client.newCall(req).execute().use { resp ->
            if (resp.code == 401 || resp.code == 403) {
                throw InstagramLoginRequiredException("Instagram session expired — please log in again.")
            }
            val raw = resp.body?.string().orEmpty()
            if (raw.trimStart().startsWith("<")) {
                throw InstagramLoginRequiredException("Instagram session expired — please log in again.")
            }
            val json = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
            parseReelsMediaApiItems(json, reelId)
        }
    }

    private fun fetchProfileAvatar(username: String): IgMediaItem {
        val req = Request.Builder()
            .url("https://www.instagram.com/$username/")
            .header("User-Agent", GOOGLEBOT_UA)
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("Profile HTTP ${resp.code}")
            val html = resp.body?.string().orEmpty()
            val m = Regex("<meta\\s+property=\"og:image\"\\s+content=\"([^\"]+)\"").find(html)
            val picUrl = m?.groupValues?.get(1)?.replace("&amp;", "&")
                ?: throw IllegalStateException("Could not find profile picture for @$username")
            return IgMediaItem(
                url = picUrl,
                isVideo = false,
                thumbnailUrl = picUrl,
                width = 0,
                height = 0,
                baseName = "${username}_profile",
                username = username,
                caption = "@$username Profile Photo",
                song = null
            )
        }
    }

    /**
     * Loads a page of posts from a public Instagram profile using Instagram's dynamic GraphQL query
     * (`PolarisLoggedOutDesktopWWWProfilePostsTabContentQuery_connection`), mirroring `a30.java` + `yn0.p/q`.
     */
    suspend fun loadProfilePage(username: String, cursor: String? = null): Result<IgProfilePage> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cleanUser = username.removePrefix("@").trim()
                var profileHtml: String? = null
                if (cursor == null || cachedLsd == null || !cachedUserIds.containsKey(cleanUser)) {
                    profileHtml = fetchProfileMetadataHtml(cleanUser)
                }

                val cachedQuery = appPrefs.getString("profile_query_cfg", null)
                if (cachedQuery != null) {
                    try {
                        return@runCatching queryProfileGraphql(cleanUser, cursor, cachedQuery)
                    } catch (_: Exception) {
                        appPrefs.edit().remove("profile_query_cfg").apply()
                    }
                }

                val html = profileHtml ?: fetchProfileMetadataHtml(cleanUser)
                val queryCfg = discoverProfileGraphqlQuery(html)
                appPrefs.edit().putString("profile_query_cfg", queryCfg).apply()
                queryProfileGraphql(cleanUser, cursor, queryCfg)
            }
        }

    private fun fetchProfileMetadataHtml(username: String): String {
        val req = Request.Builder()
            .url("https://www.instagram.com/$username/")
            .header("User-Agent", FIREFOX_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Sec-Fetch-Dest", "document")
            .header("Sec-Fetch-Mode", "navigate")
            .header("Sec-Fetch-Site", "none")
            .header("Sec-Fetch-User", "?1")
            .header("Upgrade-Insecure-Requests", "1")
            .build()

        client.newCall(req).execute().use { resp ->
            val html = resp.body?.string() ?: throw IllegalStateException("Profile HTTP ${resp.code}: empty body")
            if (!resp.isSuccessful) throw IllegalStateException("Profile HTTP ${resp.code}")

            val lsdMatch = Regex("\"LSD\",\\[\\],\\{\"token\":\"([^\"]+)\"").find(html)
                ?: throw IllegalStateException("Profile page: no LSD token found")
            cachedLsd = lsdMatch.groupValues[1]

            Regex("\"profile_pic_url\":\"([^\"]+)\"").find(html)?.let { picM ->
                val rawJson = "{\"u\":\"${picM.groupValues[1]}\"}"
                runCatching { JSONObject(rawJson).getString("u") }.getOrNull()?.let { u ->
                    cachedAvatars[username] = u
                }
            }

            val idMatch = Regex("\"all_media_count\":[^,]*,\"id\":\"(\\d+)\"").find(html)
                ?: throw IllegalStateException("Could not find @$username (account may be private or non-existent)")
            cachedUserIds[username] = idMatch.groupValues[1]
            return html
        }
    }

    private fun discoverProfileGraphqlQuery(html: String): String {
        val scriptRegex = Regex("https:\\\\?/\\\\?/static\\.cdninstagram\\.com\\\\?/rsrc\\.php\\\\?/[^\"]+?\\.js[^\"]*")
        val docIdRegex = Regex("\"PolarisLoggedOutDesktopWWWProfilePostsTabContentQuery_connection_instagramRelayOperation\",\\[\\],\\(function\\([^)]*\\)\\{\\w+\\.exports=\"(\\d+)\"")
        val varsRegex = Regex("name:\"PolarisLoggedOutDesktopWWWProfilePostsTabContentQuery_connection\",operationKind:\"query\",text:null,providedVariables:\\{([^}]*)\\}")

        val scriptUrls = scriptRegex.findAll(html)
            .map { it.value.replace("\\/", "/") }
            .distinct()
            .toList()
            .asReversed()

        var docId: String? = null
        var pvVars: List<String>? = null

        for (jsUrl in scriptUrls) {
            if (docId != null && pvVars != null) break
            val body = runCatching {
                val r = Request.Builder().url(jsUrl).header("User-Agent", FIREFOX_UA).build()
                client.newCall(r).execute().use { it.body?.string() }
            }.getOrNull() ?: continue

            if (docId == null) {
                docId = docIdRegex.find(body)?.groupValues?.get(1)
            }
            if (pvVars == null) {
                varsRegex.find(body)?.groupValues?.get(1)?.let { inside ->
                    pvVars = Regex("__relay_internal__pv__\\w+").findAll(inside).map { it.value }.distinct().toList()
                }
            }
        }

        val resolvedDocId = docId ?: throw IllegalStateException("Could not locate Instagram profile GraphQL query ID")
        val extra = pvVars.orEmpty().joinToString(",")
        return "$resolvedDocId\n$extra"
    }

    private fun queryProfileGraphql(username: String, cursor: String?, queryCfg: String): IgProfilePage {
        val parts = queryCfg.split('\n', limit = 2)
        val docId = parts[0]
        val extraVars = parts.getOrNull(1).orEmpty().split(',').filter { it.isNotBlank() }

        val userId = cachedUserIds[username]
            ?: throw IllegalStateException("Missing Instagram numeric user ID for @$username")

        val variables = JSONObject().apply {
            put("after", cursor ?: JSONObject.NULL)
            put("first", 12)
            put("id", userId)
            extraVars.forEach { put(it, false) }
        }

        val csrf = cookieStore["www.instagram.com"]?.firstOrNull { it.name == "csrftoken" }?.value.orEmpty()
        val lsd = cachedLsd.orEmpty()

        val form = FormBody.Builder()
            .add("av", "0")
            .add("__user", "0")
            .add("__a", "1")
            .add("lsd", lsd)
            .add("fb_api_caller_class", "RelayModern")
            .add("fb_api_req_friendly_name", "PolarisLoggedOutDesktopWWWProfilePostsTabContentQuery_connection")
            .add("server_timestamps", "true")
            .add("variables", variables.toString())
            .add("doc_id", docId)
            .build()

        val req = Request.Builder()
            .url("https://www.instagram.com/api/graphql")
            .header("User-Agent", FIREFOX_UA)
            .header("X-IG-App-ID", IG_APP_ID)
            .header("X-CSRFToken", csrf)
            .header("X-FB-LSD", lsd)
            .header("X-FB-Friendly-Name", "PolarisLoggedOutDesktopWWWProfilePostsTabContentQuery_connection")
            .header("X-ASBD-ID", ASBD_ID)
            .header("Origin", "https://www.instagram.com")
            .header("Referer", "https://www.instagram.com/$username/")
            .header("Sec-Fetch-Dest", "empty")
            .header("Sec-Fetch-Mode", "cors")
            .header("Sec-Fetch-Site", "same-origin")
            .post(form)
            .build()

        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (resp.code == 429) {
                throw IllegalStateException("Instagram rate-limited requests (HTTP 429). Wait a moment and retry.")
            }
            val json = runCatching { JSONObject(raw) }.getOrNull()
                ?: throw IllegalStateException("Profile query HTTP ${resp.code}: invalid JSON")
            val timeline = json.optJSONObject("data")
                ?.optJSONObject("node")
                ?.optJSONObject("polaris_ordered_timeline_connection")
                ?: throw IllegalStateException("Profile query HTTP ${resp.code}: missing timeline")

            val edges = timeline.optJSONArray("edges") ?: JSONArray()
            val posts = (0 until edges.length()).mapNotNull { idx ->
                val node = edges.optJSONObject(idx)?.optJSONObject("node") ?: return@mapNotNull null
                val code = node.optString("code").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val mediaType = when (node.optInt("media_type")) {
                    2 -> IgMediaType.VIDEO
                    8 -> IgMediaType.CAROUSEL
                    else -> IgMediaType.PHOTO
                }
                val pkLong = node.optString("pk").toLongOrNull()
                val takenAt = if (pkLong != null) ((pkLong ushr 23) + 1314220021721L) / 1000L else 0L
                val caption = node.optJSONObject("caption")?.optString("text").orEmpty()
                val thumb = node.optString("display_uri").takeIf { it.isNotBlank() }
                val count = node.optInt("carousel_media_count").coerceAtLeast(1)
                IgProfilePost(code, mediaType, takenAt, caption, thumb, count)
            }

            val pageInfo = timeline.optJSONObject("page_info")
            val nextCursor = pageInfo
                ?.takeIf { it.optBoolean("has_next_page") }
                ?.optString("end_cursor")
                ?.takeIf { it.isNotBlank() && it != cursor }

            return IgProfilePage(
                username = username,
                posts = posts,
                nextCursor = nextCursor,
                avatarUrl = cachedAvatars[username]
            )
        }
    }

    private fun extractCarouselOrSingle(
        obj: JSONObject,
        targetWidth: Int,
        baseName: String
    ): List<IgMediaItem> {
        val owner = extractUsername(obj)
        val caption = obj.optJSONObject("caption")?.optString("text")?.takeIf { it.isNotBlank() }
        val song = extractSongTitle(obj)
        val carousel = obj.optJSONArray("carousel_media")
        return if (carousel == null) {
            listOfNotNull(parseSingleMediaItem(obj, targetWidth, baseName, owner, caption, song))
        } else {
            (0 until carousel.length()).mapNotNull { idx ->
                val child = carousel.optJSONObject(idx) ?: return@mapNotNull null
                parseSingleMediaItem(child, targetWidth, "${baseName}_${idx + 1}", owner, caption, song)
            }
        }
    }

    private fun parseSingleMediaItem(
        obj: JSONObject,
        targetWidth: Int,
        baseName: String,
        username: String?,
        caption: String? = obj.optJSONObject("caption")?.optString("text")?.takeIf { it.isNotBlank() },
        song: String? = extractSongTitle(obj)
    ): IgMediaItem? {
        val imgCandidates = obj.optJSONObject("image_versions2")?.optJSONArray("candidates")
        val vidVersions = obj.optJSONArray("video_versions")

        val thumbObj = pickClosestRendition(imgCandidates, minOf(targetWidth, 640))
        val thumbUrl = thumbObj?.optString("url")?.takeIf { it.isNotBlank() }
            ?: obj.optString("display_url").takeIf { it.isNotBlank() }

        val bestVid = pickClosestRendition(vidVersions, targetWidth)
        val chosen = bestVid ?: pickClosestRendition(imgCandidates, targetWidth)
        if (chosen == null) {
            val fallback = thumbUrl ?: return null
            return IgMediaItem(fallback, false, fallback, 0, 0, baseName, username, caption, song)
        }

        val mediaUrl = chosen.optString("url")
        if (mediaUrl.isBlank()) return null

        val width = extractWidth(chosen).takeIf { it < Int.MAX_VALUE } ?: obj.optInt("original_width")
        val height = chosen.optInt("height").takeIf { it > 0 }
            ?: DIM_IN_URL_PATTERN.matcher(mediaUrl).let { m ->
                if (m.find()) m.group(2)?.toIntOrNull() else null
            }
            ?: obj.optInt("original_height")

        return IgMediaItem(
            url = mediaUrl,
            isVideo = bestVid != null,
            thumbnailUrl = thumbUrl,
            width = width,
            height = height,
            baseName = baseName,
            username = username,
            caption = caption,
            song = song
        )
    }

    private fun pickClosestRendition(arr: JSONArray?, targetWidth: Int): JSONObject? {
        if (arr == null || arr.length() == 0) return null
        val valid = (0 until arr.length())
            .mapNotNull { arr.optJSONObject(it) }
            .filter { obj ->
                val u = obj.optString("url")
                u.isNotBlank() && !CROP_STP_PATTERN.matcher(u).find()
            }
        return valid.minByOrNull { kotlin.math.abs(extractWidth(it) - targetWidth) }
    }

    private fun extractWidth(obj: JSONObject): Int {
        val w = obj.optInt("width")
        if (w > 0) return w
        val url = obj.optString("url")
        val m = DIM_IN_URL_PATTERN.matcher(url)
        if (m.find()) {
            m.group(1)?.toIntOrNull()?.let { return it }
        }
        return Int.MAX_VALUE
    }

    private fun findMediaNode(node: Any?, targetId: String): JSONObject? {
        when (node) {
            is JSONObject -> {
                val gated = node.optJSONObject("if_not_gated_logged_out")
                if (gated != null && (gated.optString("pk") == targetId || gated.optString("id") == targetId)) {
                    return gated
                }
                if ((node.optString("pk") == targetId || node.optString("id") == targetId) &&
                    (node.has("video_versions") || node.has("carousel_media") || node.has("image_versions2"))
                ) {
                    return node
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val found = findMediaNode(node.opt(keys.next()), targetId)
                    if (found != null) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findMediaNode(node.opt(i), targetId)
                    if (found != null) return found
                }
            }
        }
        return null
    }

    private fun findReelsMediaNode(node: Any?): Any? {
        when (node) {
            is JSONObject -> {
                if (node.has("xdt_api__v1__feed__reels_media")) {
                    return node.opt("xdt_api__v1__feed__reels_media")
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val found = findReelsMediaNode(node.opt(keys.next()))
                    if (found != null) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findReelsMediaNode(node.opt(i))
                    if (found != null) return found
                }
            }
        }
        return null
    }

    private fun extractUsername(obj: JSONObject): String? {
        val u = obj.optJSONObject("user") ?: obj.optJSONObject("owner")
        return u?.optString("username")?.takeIf { it.isNotBlank() }
    }

    private fun extractSongTitle(obj: JSONObject): String? {
        val clips = obj.optJSONObject("clips_metadata") ?: return null
        val musicAsset = clips.optJSONObject("music_info")?.optJSONObject("music_asset_info")
        if (musicAsset != null) {
            return listOf(musicAsset.optString("display_artist"), musicAsset.optString("title"))
                .filter { it.isNotBlank() }
                .joinToString(" - ")
                .takeIf { it.isNotBlank() }
        }
        val orig = clips.optJSONObject("original_sound_info") ?: return null
        val artist = orig.optJSONObject("ig_artist")?.optString("username").orEmpty()
        val title = orig.optString("original_audio_title")
        return listOf(artist, title).filter { it.isNotBlank() }.joinToString(" - ").takeIf { it.isNotBlank() }
    }

    private fun buildSafeBaseName(obj: JSONObject, shortCode: String): String {
        val user = extractUsername(obj)
        val rawCaption = obj.optJSONObject("caption")?.optString("text").orEmpty()
        val cleanSnippet = rawCaption
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
            .take(30)
            .trim()
            .replace(' ', '_')
        val suffix = if (cleanSnippet.isNotBlank()) shortCode.take(3) else shortCode
        return listOfNotNull(user, cleanSnippet.takeIf { it.isNotBlank() }, suffix).joinToString("_")
    }
}
