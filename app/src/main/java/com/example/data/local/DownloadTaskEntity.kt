package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.model.DownloadStatus
import com.example.model.DownloadTask
import com.example.model.MediaFormatType

@Entity(
    tableName = "download_tasks",
    indices = [Index(value = ["statusName", "createdAtMillis"])]
)
data class DownloadTaskEntity(
    @PrimaryKey val id: String,
    val mediaId: String,
    val title: String,
    val channelName: String,
    val sourcePlatform: String,
    val sourceUrl: String,
    val durationText: String,
    val thumbnailResKey: String,
    val thumbnailUrl: String?,
    val formatId: String,
    val formatLabel: String,
    val formatTypeName: String,
    val extension: String,
    val ytdlpFormatSelector: String,
    val isAudioExtraction: Boolean,
    val audioBitrateKbps: Int?,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val progressFloat: Float,
    val speedBytesPerSec: Long,
    val etaSeconds: Long,
    val statusText: String,
    val statusName: String,
    val createdAtMillis: Long,
    val completedAtMillis: Long?,
    val localFilePath: String?,
    val contentUri: String?,
    val displayFolderPath: String,
    val errorMessage: String?,
    val retryCount: Int
) {
    fun toDomain(): DownloadTask = DownloadTask(
        id = id,
        mediaId = mediaId,
        title = title,
        channelName = channelName,
        sourcePlatform = sourcePlatform,
        sourceUrl = sourceUrl,
        durationText = durationText,
        thumbnailResKey = thumbnailResKey,
        thumbnailUrl = thumbnailUrl,
        formatId = formatId,
        formatLabel = formatLabel,
        formatType = runCatching { MediaFormatType.valueOf(formatTypeName) }
            .getOrDefault(MediaFormatType.VIDEO),
        extension = extension,
        ytdlpFormatSelector = ytdlpFormatSelector,
        isAudioExtraction = isAudioExtraction,
        audioBitrateKbps = audioBitrateKbps,
        totalBytes = totalBytes,
        downloadedBytes = downloadedBytes,
        progressFloat = progressFloat,
        speedBytesPerSec = speedBytesPerSec,
        etaSeconds = etaSeconds,
        statusText = statusText,
        status = runCatching { DownloadStatus.valueOf(statusName) }
            .getOrDefault(DownloadStatus.PAUSED),
        createdAtMillis = createdAtMillis,
        completedAtMillis = completedAtMillis,
        localFilePath = localFilePath,
        contentUri = contentUri,
        displayFolderPath = displayFolderPath,
        errorMessage = errorMessage,
        retryCount = retryCount
    )

    companion object {
        fun fromDomain(task: DownloadTask): DownloadTaskEntity = DownloadTaskEntity(
            id = task.id,
            mediaId = task.mediaId,
            title = task.title,
            channelName = task.channelName,
            sourcePlatform = task.sourcePlatform,
            sourceUrl = task.sourceUrl,
            durationText = task.durationText,
            thumbnailResKey = task.thumbnailResKey,
            thumbnailUrl = task.thumbnailUrl,
            formatId = task.formatId,
            formatLabel = task.formatLabel,
            formatTypeName = task.formatType.name,
            extension = task.extension,
            ytdlpFormatSelector = task.ytdlpFormatSelector,
            isAudioExtraction = task.isAudioExtraction,
            audioBitrateKbps = task.audioBitrateKbps,
            totalBytes = task.totalBytes,
            downloadedBytes = task.downloadedBytes,
            progressFloat = task.progressFloat,
            speedBytesPerSec = task.speedBytesPerSec,
            etaSeconds = task.etaSeconds,
            statusText = task.statusText,
            statusName = task.status.name,
            createdAtMillis = task.createdAtMillis,
            completedAtMillis = task.completedAtMillis,
            localFilePath = task.localFilePath,
            contentUri = task.contentUri,
            displayFolderPath = task.displayFolderPath,
            errorMessage = task.errorMessage,
            retryCount = task.retryCount
        )
    }
}
