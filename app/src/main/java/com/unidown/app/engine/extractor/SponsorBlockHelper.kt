package com.unidown.app.engine.extractor

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.util.concurrent.TimeUnit

/**
 * Lightweight SponsorBlock API client for YouTube sponsor/selfpromo segment removal.
 */
object SponsorBlockHelper {

    private val client = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .build()

    fun extractYouTubeId(url: String): String? {
        val patterns = listOf(
            Regex("(?:youtube\\.com/watch\\?.*?v=|youtu\\.be/|youtube\\.com/shorts/|youtube\\.com/embed/)([A-Za-z0-9_-]{11})")
        )
        return patterns.firstNotNullOfOrNull { it.find(url)?.groupValues?.getOrNull(1) }
    }

    fun fetchSkipSegments(youtubeUrl: String): List<Pair<Double, Double>> {
        val videoId = extractYouTubeId(youtubeUrl) ?: return emptyList()
        val apiUrl = "https://sponsor.ajay.app/api/skipSegments?videoID=$videoId&categories=[\"sponsor\",\"selfpromo\"]"
        return runCatching {
            val req = Request.Builder().url(apiUrl).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val arr = JSONArray(resp.body?.string().orEmpty())
                val raw = mutableListOf<Pair<Double, Double>>()
                for (i in 0 until arr.length()) {
                    val seg = arr.optJSONObject(i)?.optJSONArray("segment") ?: continue
                    if (seg.length() >= 2) {
                        val s = seg.optDouble(0, -1.0)
                        val e = seg.optDouble(1, -1.0)
                        if (s >= 0.0 && e > s + 0.5) raw.add(s to e)
                    }
                }
                mergeOverlapping(raw)
            }
        }.getOrDefault(emptyList())
    }

    fun mergeOverlapping(ranges: List<Pair<Double, Double>>): List<Pair<Double, Double>> {
        if (ranges.isEmpty()) return emptyList()
        val sorted = ranges.sortedBy { it.first }
        val merged = mutableListOf(sorted[0])
        for (i in 1 until sorted.size) {
            val prev = merged.last()
            val cur = sorted[i]
            if (cur.first <= prev.second) {
                merged[merged.lastIndex] = prev.first to maxOf(prev.second, cur.second)
            } else {
                merged.add(cur)
            }
        }
        return merged
    }

    fun invertToKeepRanges(skipRanges: List<Pair<Double, Double>>, totalDurationSec: Double): List<Pair<Double, Double>> {
        if (skipRanges.isEmpty() || totalDurationSec <= 0.5) return emptyList()
        val keeps = mutableListOf<Pair<Double, Double>>()
        var cursor = 0.0
        for ((s, e) in mergeOverlapping(skipRanges)) {
            val clampedStart = s.coerceIn(0.0, totalDurationSec)
            val clampedEnd = e.coerceIn(0.0, totalDurationSec)
            if (clampedStart - cursor >= 0.5) {
                keeps.add(cursor to clampedStart)
            }
            if (clampedEnd > cursor) cursor = clampedEnd
        }
        if (totalDurationSec - cursor >= 0.5) {
            keeps.add(cursor to totalDurationSec)
        }
        return keeps
    }
}
