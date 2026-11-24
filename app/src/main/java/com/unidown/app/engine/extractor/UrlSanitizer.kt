package com.unidown.app.engine.extractor

import java.net.URI

/**
 * Strips common tracking & analytics query parameters from shared/pasted URLs
 * while preserving media-identifying parameters (v, list, index, t, story_media_id, etc.).
 */
object UrlSanitizer {

    private val TRACKING_PARAMS = setOf(
        "si", "igsh", "igshid", "fbclid", "gclid", "dclid", "msclkid",
        "mc_cid", "mc_eid", "feature", "pp", "s", "ref", "ref_src", "ref_url",
        "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content", "utm_id",
        "_r", "_t", "sender_device", "sender_web_id", "is_from_webapp"
    )

    fun cleanUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return trimmed
        return try {
            val uri = URI(trimmed)
            val query = uri.rawQuery ?: return trimmed
            val kept = query.split('&')
                .filter { it.isNotBlank() }
                .filter { param ->
                    val key = param.substringBefore('=').lowercase()
                    key !in TRACKING_PARAMS
                }
            val newQuery = if (kept.isEmpty()) null else kept.joinToString("&")
            URI(uri.scheme, uri.rawAuthority, uri.rawPath, newQuery, uri.rawFragment).toString()
        } catch (_: Exception) {
            trimmed
        }
    }
}
