package com.unidown.app.data.model

import com.google.gson.annotations.SerializedName
import java.io.File

data class UrlRequest(
    @SerializedName("headers") val headers: Map<String, String>? = null
)

data class MediaUrl(
    @SerializedName("url") val url: String,
    @SerializedName("extension") val extension: String = "mp4",
    @SerializedName("range") val range: Long = 6_291_456L,
    @SerializedName("request") val request: UrlRequest? = null,
    @SerializedName("formatId") val formatId: String? = null
)

data class MediaLink(
    @SerializedName("quality") val quality: String? = "Original",
    @SerializedName("extension") val extension: String = "mp4",
    @SerializedName("size") val sizeBytes: Long? = null,
    @SerializedName("thumbnail") val thumbnail: String? = null,
    @SerializedName("urls") val urls: List<MediaUrl> = emptyList(),
    @SerializedName("commands") val commands: List<String>? = null,
    @SerializedName("formatId") val formatId: String? = null,
    @SerializedName("vcodec") val vcodec: String? = null,
    @SerializedName("acodec") val acodec: String? = null,
    @SerializedName("fps") val fps: Int? = null,
    @SerializedName("isAudioOnly") val isAudioOnly: Boolean = false,
    @SerializedName("hasWatermark") val hasWatermark: Boolean? = null
)

data class SubtitleTrack(
    @SerializedName("lang") val lang: String,
    @SerializedName("ext") val ext: String,
    @SerializedName("url") val url: String
)

data class DownloadInfoModel(
    @SerializedName("title") val title: String = "Media",
    @SerializedName("site") val site: String = "Direct",
    @SerializedName("url") val url: String = "",
    @SerializedName("username") val username: String = "",
    @SerializedName("source") val source: Int = 0,
    @SerializedName("thumbnail") val thumbnail: String? = null,
    @SerializedName("links") val links: List<MediaLink> = emptyList(),
    @SerializedName("subtitles") val subtitles: List<SubtitleTrack> = emptyList(),
    @SerializedName("durationSec") val durationSec: Long? = null
)

data class DownloadInfoScriptOutput(
    @SerializedName("scriptString") val scriptString: String? = null,
    @SerializedName("error") val error: String? = null
)

data class PlaylistEntry(
    val title: String,
    val url: String,
    val durationSec: Long = 0L
)

enum class FileCategory {
    FOLDERS, VIDEOS, AUDIO, IMAGES, DOCUMENTS, ARCHIVES, VAULT, TRASH
}

data class FileItem(
    val file: File,
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModified: Long,
    val extension: String,
    val isPinned: Boolean = false,
    val childCount: Int = 0
)

data class DuplicateGroup(
    val sha256: String,
    val sizeBytes: Long,
    val files: List<FileItem>
)

data class MediaMetadataInfo(
    val fileName: String,
    val path: String,
    val sizeBytes: Long,
    val formatName: String?,
    val durationSec: Double?,
    val bitRate: Long?,
    val videoCodec: String?,
    val resolution: String?,
    val audioCodec: String?,
    val sampleRate: String?,
    val channels: Int?
)
