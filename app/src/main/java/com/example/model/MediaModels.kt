package com.example.model

import androidx.annotation.DrawableRes
import com.example.R
import com.squareup.moshi.JsonClass

enum class MainTab {
    DISCOVER,
    BROWSER,
    MY_FILES,
    DOWNLOADS
}

enum class MyFilesFilter(val label: String) {
    ALL("All"),
    VIDEO("Videos"),
    AUDIO("Audio")
}

enum class MediaCategory(val label: String) {
    ALL("For You"),
    VIDEO("Video"),
    MUSIC("Music"),
    TRENDING("Trending"),
    SHORTS("Shorts"),
    LIVE("Live"),
    BOOKMARKS("Saved")
}

enum class MediaFormatType {
    AUDIO,
    VIDEO
}

@JsonClass(generateAdapter = true)
data class MediaFormatOption(
    val id: String,
    val type: MediaFormatType,
    val label: String,
    val subtitleTag: String,
    val extension: String,
    val qualityBadge: String,
    val estimatedSizeBytes: Long,
    val estimatedSizeText: String,
    val ytdlpFormatSelector: String = "best",
    val isAudioExtraction: Boolean = false,
    val audioBitrateKbps: Int? = null
)

@JsonClass(generateAdapter = true)
data class MediaItem(
    val id: String,
    val title: String,
    val channelName: String,
    val sourcePlatform: String,
    val sourceUrl: String,
    val durationText: String,
    val durationSeconds: Int,
    val viewCountText: String,
    val category: MediaCategory,
    val isHot: Boolean = false,
    val isLive: Boolean = false,
    val thumbnailResKey: String,
    val thumbnailUrl: String? = null,
    val formats: List<MediaFormatOption>
) {
    @DrawableRes
    fun resolvedDrawable(): Int = when (thumbnailResKey) {
        "music" -> R.drawable.img_thumb_music_1796670462713
        "nature" -> R.drawable.img_thumb_nature_1796670462662
        "gaming" -> R.drawable.img_thumb_gaming_1796670463313
        "vlog" -> R.drawable.img_thumb_vlog_1796670463894
        else -> R.drawable.img_thumb_music_1796670462713
    }
}

enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    PROCESSING,
    PAUSED,
    COMPLETED,
    FAILED
}

@JsonClass(generateAdapter = true)
data class DownloadTask(
    val id: String,
    val mediaId: String,
    val title: String,
    val channelName: String,
    val sourcePlatform: String,
    val sourceUrl: String,
    val durationText: String,
    val thumbnailResKey: String,
    val thumbnailUrl: String? = null,
    val formatId: String,
    val formatLabel: String,
    val formatType: MediaFormatType,
    val extension: String,
    val ytdlpFormatSelector: String = "best",
    val isAudioExtraction: Boolean = false,
    val audioBitrateKbps: Int? = null,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val progressFloat: Float = 0f,
    val speedBytesPerSec: Long,
    val etaSeconds: Long = -1L,
    val statusText: String = "Queued...",
    val status: DownloadStatus,
    val createdAtMillis: Long,
    val completedAtMillis: Long? = null,
    val localFilePath: String? = null,
    val contentUri: String? = null,
    val displayFolderPath: String = "Downloads/ZEUS",
    val errorMessage: String? = null,
    val retryCount: Int = 0
) {
    val progressFraction: Float
        get() = when {
            status == DownloadStatus.COMPLETED -> 1f
            progressFloat > 0f -> progressFloat.coerceIn(0f, 1f)
            totalBytes <= 0L -> 0f
            else -> (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        }

    val progressPercent: Int
        get() = (progressFraction * 100f).toInt().coerceIn(0, 100)

    @DrawableRes
    fun resolvedDrawable(): Int = when (thumbnailResKey) {
        "music" -> R.drawable.img_thumb_music_1796670462713
        "nature" -> R.drawable.img_thumb_nature_1796670462662
        "gaming" -> R.drawable.img_thumb_gaming_1796670463313
        "vlog" -> R.drawable.img_thumb_vlog_1796670463894
        else -> R.drawable.img_thumb_music_1796670462713
    }
}

data class SamplePreset(
    val id: String,
    val label: String,
    val url: String,
    val platform: String
)

data class MediaAnalyzeResult(
    val mediaItem: MediaItem?,
    val filteredCatalog: List<MediaItem>,
    val isDirectUrlMatch: Boolean,
    val errorMessage: String? = null
)
