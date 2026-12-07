package com.example.services

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.ZeusApplication
import com.example.model.DownloadStatus
import com.example.model.DownloadTask
import com.example.model.MediaAnalyzeResult
import com.example.model.MediaCategory
import com.example.model.MediaFormatOption
import com.example.model.MediaFormatType
import com.example.model.MediaItem
import com.example.model.SamplePreset
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.mapper.VideoFormat
import com.yausername.youtubedl_android.mapper.VideoInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.util.Locale
import kotlin.math.abs

data class DownloadProgressUpdate(
    val progressFraction: Float,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
    val etaSeconds: Long,
    val status: DownloadStatus,
    val statusText: String
)

data class SavedMediaResult(
    val contentUri: String?,
    val localFilePath: String?,
    val displayFolderPath: String,
    val fileSizeBytes: Long
)

private data class CachedMediaEntry(
    val item: MediaItem,
    val cachedAtMillis: Long
)

class MediaService {

    companion object {
        private val SPEED_REGEX = Regex("""at\s+~?([0-9]+(?:\.[0-9]+)?)\s*(Gi?B|Mi?B|Ki?B|B)/s""", RegexOption.IGNORE_CASE)
        private val TOTAL_SIZE_REGEX = Regex("""of\s+~?([0-9]+(?:\.[0-9]+)?)\s*(Gi?B|Mi?B|Ki?B|B)""", RegexOption.IGNORE_CASE)
        private val URL_EXTRACT_REGEX = Regex("""(https?://[^\s<>"'\)\]]+)""", RegexOption.IGNORE_CASE)

        private const val METADATA_CACHE_TTL_MS = 10 * 60 * 1000L
        private const val MAX_METADATA_CACHE_ENTRIES = 24
        private val metadataCacheLock = Any()
        private val metadataCache = object : LinkedHashMap<String, CachedMediaEntry>(
            MAX_METADATA_CACHE_ENTRIES,
            0.75f,
            true
        ) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, CachedMediaEntry>?
            ): Boolean = size > MAX_METADATA_CACHE_ENTRIES
        }

        // Gate concurrent FFmpeg remux/transcode executions to 1 at a time to avoid CPU/RAM spikes
        private val ffmpegSemaphore = Semaphore(1)

        fun cleanupStaleStagingCache(
            context: Context,
            maxAgeMillis: Long = 4 * 60 * 60 * 1000L
        ) {
            runCatching {
                val stagingRoot = File(context.cacheDir, "zeus_staging")
                if (!stagingRoot.exists() || !stagingRoot.isDirectory) return
                val cutoff = System.currentTimeMillis() - maxAgeMillis
                stagingRoot.listFiles()?.forEach { child ->
                    if (child.lastModified() < cutoff) {
                        child.deleteRecursively()
                    }
                }
            }
        }

        fun clearMetadataCache() {
            synchronized(metadataCacheLock) {
                metadataCache.clear()
            }
        }

        fun getCachedMediaInfo(
            url: String,
            nowMillis: Long = System.currentTimeMillis()
        ): MediaItem? {
            val key = url.trim()
            if (key.isEmpty()) return null
            synchronized(metadataCacheLock) {
                val cached = metadataCache[key] ?: return null
                return if ((nowMillis - cached.cachedAtMillis) < METADATA_CACHE_TTL_MS) {
                    cached.item
                } else {
                    metadataCache.remove(key)
                    null
                }
            }
        }

        fun putCachedMediaInfo(
            url: String,
            item: MediaItem,
            timestampMillis: Long = System.currentTimeMillis()
        ) {
            val key = url.trim()
            if (key.isNotEmpty()) {
                synchronized(metadataCacheLock) {
                    metadataCache[key] = CachedMediaEntry(item, timestampMillis)
                }
            }
        }

        fun buildMetadataRequest(url: String): YoutubeDLRequest {
            return YoutubeDLRequest(url.trim()).apply {
                addOption("--no-playlist")
                addOption("--skip-download")
                addOption("--no-warnings")
                addOption("--no-write-subs")
                addOption("--no-write-auto-subs")
                addOption("--no-write-comments")
                addOption("--no-check-formats")
                addOption("--socket-timeout", "10")
                addOption("--retries", "2")
            }
        }

        fun extractFirstUrl(rawText: String?): String? {
            if (rawText.isNullOrBlank()) return null
            val match = URL_EXTRACT_REGEX.find(rawText.trim()) ?: return null
            return match.value.trimEnd('.', ',', ';', '!', '?')
        }

        fun isLikelyMediaUrl(text: String?): Boolean {
            val url = extractFirstUrl(text) ?: return false
            val lower = url.lowercase(Locale.US)
            return lower.startsWith("http://") || lower.startsWith("https://")
        }

        fun isRetryableNetworkError(throwable: Throwable): Boolean {
            val lower = (throwable.message ?: throwable.localizedMessage ?: "").lowercase(Locale.US)
            if (lower.contains("cancel") || lower.contains("destroyed") || lower.contains("interrupted")) {
                return false
            }
            return lower.contains("timed out") ||
                lower.contains("timeout") ||
                lower.contains("connection reset") ||
                lower.contains("unable to resolve host") ||
                lower.contains("temporary failure") ||
                lower.contains("http error 5") ||
                lower.contains("http error 429") ||
                lower.contains("socket") ||
                lower.contains("eof") ||
                lower.contains("broken pipe")
        }

        fun formatBytes(bytes: Long): String {
            if (bytes <= 0L) return "Unknown size"
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
            val mb = kb / 1024.0
            if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
            val gb = mb / 1024.0
            return String.format(Locale.US, "%.2f GB", gb)
        }

        fun formatSpeed(bytesPerSec: Long): String {
            if (bytesPerSec <= 0L) return "0 KB/s"
            val mbPerSec = bytesPerSec / (1024.0 * 1024.0)
            return if (mbPerSec >= 1.0) {
                String.format(Locale.US, "%.1f MB/s", mbPerSec)
            } else {
                val kbPerSec = bytesPerSec / 1024.0
                String.format(Locale.US, "%.0f KB/s", kbPerSec)
            }
        }

        fun formatEta(etaSeconds: Long): String {
            if (etaSeconds <= 0L) return "Calculating..."
            return when {
                etaSeconds < 60 -> "${etaSeconds}s left"
                etaSeconds < 3600 -> "${etaSeconds / 60}m ${etaSeconds % 60}s left"
                else -> "${etaSeconds / 3600}h ${(etaSeconds % 3600) / 60}m left"
            }
        }

        fun mapYoutubeDlError(throwable: Throwable): String {
            val raw = (throwable.message ?: throwable.localizedMessage ?: "").trim()
            val lower = raw.lowercase(Locale.US)
            return when {
                lower.contains("cancel") || lower.contains("destroyed") || lower.contains("interrupted") ->
                    "Download canceled"
                lower.contains("private video") || lower.contains("members-only") || lower.contains("permission") ->
                    "This video is private or restricted to members."
                lower.contains("sign in to confirm your age") || lower.contains("age-restricted") ->
                    "Age-restricted video cannot be accessed without sign-in."
                lower.contains("geo") || lower.contains("not available in your country") ->
                    "This content is geo-restricted in your region."
                lower.contains("unsupported url") || lower.contains("no suitable extractor") ->
                    "This URL or platform is not supported by yt-dlp."
                lower.contains("video unavailable") || lower.contains("404") || lower.contains("removed") ->
                    "Video is unavailable or has been removed."
                lower.contains("unable to resolve host") || lower.contains("timed out") || lower.contains("network") ->
                    "Network connection failed. Check your internet and try again."
                raw.isNotBlank() ->
                    raw.lineSequence().lastOrNull { it.isNotBlank() }?.take(140)
                        ?: "Extraction failed."
                else -> "Failed to extract media from this link."
            }
        }

        private fun parseUnitToBytes(valueStr: String, unit: String): Long {
            val value = valueStr.toDoubleOrNull() ?: return 0L
            return when (unit.lowercase(Locale.US)) {
                "b" -> value.toLong()
                "kb", "kib" -> (value * 1024.0).toLong()
                "mb", "mib" -> (value * 1024.0 * 1024.0).toLong()
                "gb", "gib" -> (value * 1024.0 * 1024.0 * 1024.0).toLong()
                else -> 0L
            }
        }
    }

    val samplePresets: List<SamplePreset> = listOf(
        SamplePreset(
            id = "preset_1",
            label = "Big Buck Bunny",
            url = "https://www.youtube.com/watch?v=aqz-KE-bpKQ",
            platform = "YouTube"
        ),
        SamplePreset(
            id = "preset_2",
            label = "Blender Sintel",
            url = "https://www.youtube.com/watch?v=eRsGyueVLvQ",
            platform = "YouTube"
        ),
        SamplePreset(
            id = "preset_3",
            label = "Vimeo Staff Pick",
            url = "https://vimeo.com/1084537",
            platform = "Vimeo"
        ),
        SamplePreset(
            id = "preset_4",
            label = "SoundCloud Demo",
            url = "https://soundcloud.com/forss/flickermood",
            platform = "SoundCloud"
        )
    )

    fun fetchDiscoverFeed(): List<MediaItem> = builtInCatalog()

    suspend fun updateYtDlpEngine(context: Context): Result<String> = withContext(Dispatchers.IO) {
        val initResult = ZeusApplication.ensureEnginesInitialized(context)
        if (initResult.isFailure) {
            return@withContext Result.failure(
                initResult.exceptionOrNull() ?: IllegalStateException("Engine initialization failed")
            )
        }
        return@withContext try {
            val status = YoutubeDL.getInstance().updateYoutubeDL(
                context.applicationContext,
                YoutubeDL.UpdateChannel.STABLE
            )
            clearMetadataCache()
            val message = when (status) {
                YoutubeDL.UpdateStatus.DONE -> "yt-dlp engine updated to latest stable"
                YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "yt-dlp engine is already up to date"
                else -> "yt-dlp engine update completed"
            }
            Result.success(message)
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    suspend fun analyzeUrlOrQuery(
        context: Context,
        rawInput: String,
        currentCatalog: List<MediaItem>
    ): MediaAnalyzeResult {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return MediaAnalyzeResult(
                mediaItem = null,
                filteredCatalog = currentCatalog,
                isDirectUrlMatch = false
            )
        }

        val extractedUrl = extractFirstUrl(trimmed)
        if (extractedUrl != null || isUrlInput(trimmed)) {
            val targetUrl = extractedUrl ?: trimmed
            return extractMediaInfo(context, targetUrl).fold(
                onSuccess = { extracted ->
                    MediaAnalyzeResult(
                        mediaItem = extracted,
                        filteredCatalog = currentCatalog,
                        isDirectUrlMatch = true
                    )
                },
                onFailure = { error ->
                    MediaAnalyzeResult(
                        mediaItem = null,
                        filteredCatalog = currentCatalog,
                        isDirectUrlMatch = true,
                        errorMessage = mapYoutubeDlError(error)
                    )
                }
            )
        }

        val q = trimmed.lowercase(Locale.US)
        val filtered = currentCatalog.filter { item ->
            item.title.lowercase(Locale.US).contains(q) ||
                item.channelName.lowercase(Locale.US).contains(q) ||
                item.sourcePlatform.lowercase(Locale.US).contains(q) ||
                item.category.label.lowercase(Locale.US).contains(q)
        }
        return MediaAnalyzeResult(
            mediaItem = null,
            filteredCatalog = filtered,
            isDirectUrlMatch = false,
            errorMessage = if (filtered.isEmpty()) "No matches for \"$trimmed\". Paste any media URL to extract." else null
        )
    }

    suspend fun extractMediaInfo(
        context: Context,
        url: String,
        forceRefresh: Boolean = false
    ): Result<MediaItem> = withContext(Dispatchers.IO) {
        val normalizedKey = url.trim()
        if (!forceRefresh) {
            getCachedMediaInfo(normalizedKey)?.let { cachedItem ->
                return@withContext Result.success(cachedItem)
            }
        }

        currentCoroutineContext().ensureActive()
        val initResult = ZeusApplication.ensureEnginesInitialized(context)
        if (initResult.isFailure) {
            return@withContext Result.failure(
                initResult.exceptionOrNull() ?: IllegalStateException("yt-dlp engine failed to initialize")
            )
        }
        currentCoroutineContext().ensureActive()

        return@withContext try {
            val request = buildMetadataRequest(normalizedKey)
            val info: VideoInfo = runInterruptible(Dispatchers.IO) {
                YoutubeDL.getInstance().getInfo(request)
            }
            currentCoroutineContext().ensureActive()

            val durationSec = info.duration.coerceAtLeast(1)
            val mins = durationSec / 60
            val secs = durationSec % 60
            val durationText = String.format(Locale.US, "%02d:%02d", mins, secs)

            val platform = normalizePlatform(info.extractorKey, normalizedKey)
            val title = info.title?.takeIf { it.isNotBlank() } ?: "Untitled Media"
            val channel = info.uploader?.takeIf { it.isNotBlank() } ?: platform
            val resolvedUrl = info.webpageUrl?.takeIf { it.isNotBlank() } ?: normalizedKey
            val formats = buildFormatsFromVideoInfo(info.formats, durationSec)

            val thumbKey = when (platform) {
                "SoundCloud" -> "music"
                "Vimeo" -> "vlog"
                "TikTok" -> "gaming"
                else -> listOf("nature", "music", "gaming", "vlog")[abs(normalizedKey.hashCode()) % 4]
            }

            val mediaItem = MediaItem(
                id = info.id?.takeIf { it.isNotBlank() } ?: "ytdlp_${abs(normalizedKey.hashCode())}",
                title = title,
                channelName = channel,
                sourcePlatform = platform,
                sourceUrl = resolvedUrl,
                durationText = durationText,
                durationSeconds = durationSec,
                viewCountText = "$platform Stream",
                category = if (platform == "SoundCloud") MediaCategory.MUSIC else MediaCategory.VIDEO,
                isHot = true,
                isLive = false,
                thumbnailResKey = thumbKey,
                thumbnailUrl = info.thumbnail,
                formats = formats
            )

            putCachedMediaInfo(normalizedKey, mediaItem)
            if (resolvedUrl != normalizedKey) {
                putCachedMediaInfo(resolvedUrl, mediaItem)
            }

            Result.success(mediaItem)
        } catch (e: CancellationException) {
            throw e
        } catch (e: YoutubeDLException) {
            Result.failure(e)
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    suspend fun executeDownload(
        context: Context,
        task: DownloadTask,
        isCanceledOrPaused: () -> Boolean = { false },
        onProgress: (DownloadProgressUpdate) -> Unit
    ): Result<SavedMediaResult> = withContext(Dispatchers.IO) {
        val initResult = ZeusApplication.ensureEnginesInitialized(context)
        if (initResult.isFailure) {
            return@withContext Result.failure(
                initResult.exceptionOrNull() ?: IllegalStateException("Media engine not initialized")
            )
        }

        val maxAttempts = 3
        val backoffDelaysMs = longArrayOf(2_000L, 4_000L, 8_000L)
        var embedThumbnail = task.isAudioExtraction
        var lastError: Throwable = IllegalStateException("Download failed")
        val stagingDir = File(context.cacheDir, "zeus_staging/${task.id}")

        try {
            for (attempt in 0 until maxAttempts) {
                if (isCanceledOrPaused()) {
                    return@withContext Result.failure(CancellationException("Download paused or canceled"))
                }

                stagingDir.mkdirs()

                try {
                    val request = YoutubeDLRequest(task.sourceUrl).apply {
                        addOption("--newline")
                        addOption("--no-mtime")
                        addOption("--no-playlist")
                        addOption("--continue")
                        addOption("--no-post-overwrites")
                        addOption("--concurrent-fragments", "4")
                        addOption("--socket-timeout", "15")
                        addOption("--retries", "3")
                        addOption("--fragment-retries", "3")
                        addOption("--restrict-filenames")
                        addOption("-o", "${stagingDir.absolutePath}/%(title).70s.%(ext)s")

                        if (task.isAudioExtraction) {
                            if (task.extension.equals("m4a", ignoreCase = true)) {
                                // Prefer direct native M4A/AAC audio stream to skip heavy transcoding when possible
                                addOption("-f", "bestaudio[ext=m4a]/bestaudio/best")
                            } else {
                                addOption("-f", "bestaudio/best")
                            }
                            addOption("-x")
                            addOption("--audio-format", task.extension)
                            val kbps = task.audioBitrateKbps ?: 128
                            addOption("--audio-quality", "${kbps}K")
                            addOption("--add-metadata")
                            if (embedThumbnail) {
                                addOption("--embed-thumbnail")
                            }
                        } else {
                            addOption("-f", task.ytdlpFormatSelector)
                            addOption("--merge-output-format", "mp4")
                        }
                    }

                    var latestTotalBytes = task.totalBytes
                    val needsFfmpegGuard = task.isAudioExtraction

                    suspend fun runExecution() {
                        YoutubeDL.getInstance().execute(request, task.id) { progress, etaInSeconds, line ->
                            val rawLine = line
                            val lowerLine = rawLine.lowercase(Locale.US)

                            val parsedSpeed = SPEED_REGEX.find(rawLine)?.let { match ->
                                parseUnitToBytes(match.groupValues[1], match.groupValues[2])
                            } ?: 0L

                            val parsedTotal = TOTAL_SIZE_REGEX.find(rawLine)?.let { match ->
                                parseUnitToBytes(match.groupValues[1], match.groupValues[2])
                            } ?: 0L
                            if (parsedTotal > 0L) {
                                latestTotalBytes = parsedTotal
                            }

                            val isFfmpegStep = lowerLine.contains("[extractaudio]") ||
                                lowerLine.contains("[merger]") ||
                                lowerLine.contains("ffmpeg") ||
                                lowerLine.contains("[metadata]") ||
                                lowerLine.contains("[embedthumbnail]")

                            val fraction = if (progress >= 0f) (progress / 100f).coerceIn(0f, 1f) else 0f
                            val downloadedBytes = if (latestTotalBytes > 0L) {
                                (latestTotalBytes * fraction).toLong()
                            } else {
                                0L
                            }

                            val status = if (isFfmpegStep) DownloadStatus.PROCESSING else DownloadStatus.DOWNLOADING
                            val statusText = when {
                                lowerLine.contains("[extractaudio]") -> "Extracting ${task.extension.uppercase()} via FFmpeg..."
                                lowerLine.contains("[embedthumbnail]") -> "Embedding cover art..."
                                lowerLine.contains("[merger]") -> "Remuxing MP4 container..."
                                isFfmpegStep -> "Finalizing media..."
                                parsedSpeed > 0L -> "${formatSpeed(parsedSpeed)} · Downloading..."
                                else -> "Downloading stream..."
                            }

                            onProgress(
                                DownloadProgressUpdate(
                                    progressFraction = fraction,
                                    downloadedBytes = downloadedBytes,
                                    totalBytes = latestTotalBytes,
                                    speedBytesPerSec = parsedSpeed,
                                    etaSeconds = etaInSeconds,
                                    status = status,
                                    statusText = statusText
                                )
                            )
                        }
                    }

                    if (needsFfmpegGuard) {
                        ffmpegSemaphore.acquire()
                        try {
                            runExecution()
                        } finally {
                            ffmpegSemaphore.release()
                        }
                    } else {
                        runExecution()
                    }

                    val producedFile = stagingDir.listFiles()
                        ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
                        ?.maxByOrNull { it.length() }
                        ?: throw IllegalStateException("Download completed but output file was not found.")

                    onProgress(
                        DownloadProgressUpdate(
                            progressFraction = 0.99f,
                            downloadedBytes = producedFile.length(),
                            totalBytes = producedFile.length(),
                            speedBytesPerSec = 0L,
                            etaSeconds = 0L,
                            status = DownloadStatus.PROCESSING,
                            statusText = "Saving to Downloads/ZEUS..."
                        )
                    )

                    val saved = saveToZeusDownloadsFolder(
                        context = context,
                        sourceFile = producedFile,
                        extension = producedFile.extension.ifBlank { task.extension },
                        isAudio = task.formatType == MediaFormatType.AUDIO
                    )

                    return@withContext Result.success(saved)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    lastError = e
                    if (isCanceledOrPaused()) {
                        return@withContext Result.failure(e)
                    }

                    val msgLower = (e.message ?: "").lowercase(Locale.US)
                    if (embedThumbnail && (msgLower.contains("thumbnail") || msgLower.contains("atomicparsley") || msgLower.contains("mutagen"))) {
                        embedThumbnail = false
                        onProgress(
                            DownloadProgressUpdate(
                                progressFraction = 0.85f,
                                downloadedBytes = task.downloadedBytes,
                                totalBytes = task.totalBytes,
                                speedBytesPerSec = 0L,
                                etaSeconds = -1L,
                                status = DownloadStatus.PROCESSING,
                                statusText = "Retrying audio export without cover embed..."
                            )
                        )
                        continue
                    }

                    if (attempt < maxAttempts - 1 && isRetryableNetworkError(e)) {
                        val waitMs = backoffDelaysMs[attempt]
                        onProgress(
                            DownloadProgressUpdate(
                                progressFraction = task.progressFraction,
                                downloadedBytes = task.downloadedBytes,
                                totalBytes = task.totalBytes,
                                speedBytesPerSec = 0L,
                                etaSeconds = -1L,
                                status = DownloadStatus.DOWNLOADING,
                                statusText = "Network drop · Retrying in ${waitMs / 1000}s..."
                            )
                        )
                        delay(waitMs)
                    } else {
                        return@withContext Result.failure(e)
                    }
                }
            }
        } finally {
            // Preserve .part files only if explicitly paused so --continue can resume later; otherwise clean up
            if (!isCanceledOrPaused()) {
                stagingDir.deleteRecursively()
            }
        }

        Result.failure(lastError)
    }

    fun cancelDownloadProcess(taskId: String) {
        runCatching {
            YoutubeDL.getInstance().destroyProcessById(taskId)
        }
    }

    fun deleteStagingDirForTask(context: Context, taskId: String) {
        runCatching {
            File(context.cacheDir, "zeus_staging/$taskId").deleteRecursively()
        }
    }

    suspend fun deleteSavedFile(context: Context, task: DownloadTask) = withContext(Dispatchers.IO) {
        task.contentUri?.let { uriStr ->
            runCatching {
                context.contentResolver.delete(Uri.parse(uriStr), null, null)
            }
        }
        task.localFilePath?.let { path ->
            runCatching {
                val file = File(path)
                if (file.exists()) file.delete()
            }
        }
    }

    suspend fun renameSavedFile(
        context: Context,
        task: DownloadTask,
        rawNewTitle: String
    ): Result<DownloadTask> = withContext(Dispatchers.IO) {
        val cleanTitle = rawNewTitle.trim().replace(Regex("""[\\/:*?"<>|]"""), "_")
        if (cleanTitle.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Filename cannot be empty"))
        }
        val ext = task.extension.ifBlank { "mp4" }
        val newDisplayName = if (cleanTitle.lowercase(Locale.US).endsWith(".${ext.lowercase(Locale.US)}")) {
            cleanTitle
        } else {
            "$cleanTitle.$ext"
        }

        return@withContext runCatching {
            if (!task.contentUri.isNullOrBlank()) {
                val uri = Uri.parse(task.contentUri)
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, newDisplayName)
                }
                context.contentResolver.update(uri, values, null, null)
                task.copy(
                    title = cleanTitle.removeSuffix(".$ext"),
                    displayFolderPath = "Downloads/ZEUS/$newDisplayName"
                )
            } else if (!task.localFilePath.isNullOrBlank()) {
                val existing = File(task.localFilePath)
                if (!existing.exists()) throw IllegalStateException("File no longer exists on storage")
                val target = File(existing.parentFile, newDisplayName)
                if (!existing.renameTo(target)) {
                    throw IllegalStateException("Unable to rename file on device storage")
                }
                task.copy(
                    title = cleanTitle.removeSuffix(".$ext"),
                    localFilePath = target.absolutePath,
                    displayFolderPath = "Downloads/ZEUS/$newDisplayName"
                )
            } else {
                task.copy(title = cleanTitle)
            }
        }
    }

    suspend fun scanDownloadsZeusFolder(context: Context): List<DownloadTask> = withContext(Dispatchers.IO) {
        val discovered = mutableListOf<DownloadTask>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val projection = arrayOf(
                MediaStore.Downloads._ID,
                MediaStore.Downloads.DISPLAY_NAME,
                MediaStore.Downloads.MIME_TYPE,
                MediaStore.Downloads.SIZE,
                MediaStore.Downloads.DATE_MODIFIED,
                MediaStore.Downloads.RELATIVE_PATH
            )
            val selection = "${MediaStore.Downloads.RELATIVE_PATH} LIKE ?"
            val selectionArgs = arrayOf("%Downloads/ZEUS%")
            val sortOrder = "${MediaStore.Downloads.DATE_MODIFIED} DESC"

            runCatching {
                resolver.query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    projection,
                    selection,
                    selectionArgs,
                    sortOrder
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID)
                    val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)
                    val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.MIME_TYPE)
                    val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.SIZE)
                    val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DATE_MODIFIED)

                    while (cursor.moveToNext()) {
                        val mediaId = cursor.getLong(idCol)
                        val displayName = cursor.getString(nameCol) ?: continue
                        val mime = cursor.getString(mimeCol).orEmpty()
                        val sizeBytes = cursor.getLong(sizeCol)
                        val modifiedMillis = cursor.getLong(dateCol) * 1000L
                        val ext = displayName.substringAfterLast('.', "").lowercase(Locale.US)
                        val isAudio = mime.startsWith("audio/") || ext in setOf("mp3", "m4a", "aac", "ogg", "opus", "wav", "flac")
                        if (!isAudio && !mime.startsWith("video/") && ext !in setOf("mp4", "mkv", "webm", "mov")) {
                            continue
                        }
                        val contentUri = ContentUris.withAppendedId(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                            mediaId
                        ).toString()

                        discovered += DownloadTask(
                            id = "ms_$mediaId",
                            mediaId = "ms_$mediaId",
                            title = displayName.substringBeforeLast('.', displayName),
                            channelName = "ZEUS Local Storage",
                            sourcePlatform = "Downloads/ZEUS",
                            sourceUrl = "",
                            durationText = if (isAudio) "Audio" else "Video",
                            thumbnailResKey = if (isAudio) "music" else "nature",
                            thumbnailUrl = null,
                            formatId = ext.ifBlank { if (isAudio) "mp3" else "mp4" },
                            formatLabel = ext.uppercase(Locale.US).ifBlank { if (isAudio) "AUDIO" else "MP4" },
                            formatType = if (isAudio) MediaFormatType.AUDIO else MediaFormatType.VIDEO,
                            extension = ext.ifBlank { if (isAudio) "mp3" else "mp4" },
                            totalBytes = sizeBytes,
                            downloadedBytes = sizeBytes,
                            progressFloat = 1f,
                            speedBytesPerSec = 0L,
                            etaSeconds = 0L,
                            statusText = "Saved in Downloads/ZEUS",
                            status = DownloadStatus.COMPLETED,
                            createdAtMillis = modifiedMillis,
                            completedAtMillis = modifiedMillis,
                            localFilePath = null,
                            contentUri = contentUri,
                            displayFolderPath = "Downloads/ZEUS/$displayName"
                        )
                    }
                }
            }
        } else {
            val baseDownloads = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
            val zeusDir = File(baseDownloads, "ZEUS")
            if (zeusDir.exists() && zeusDir.isDirectory) {
                zeusDir.listFiles()
                    ?.filter { it.isFile && it.length() > 0L }
                    ?.sortedByDescending { it.lastModified() }
                    ?.forEach { file ->
                        val ext = file.extension.lowercase(Locale.US)
                        val isAudio = ext in setOf("mp3", "m4a", "aac", "ogg", "opus", "wav", "flac")
                        if (isAudio || ext in setOf("mp4", "mkv", "webm", "mov")) {
                            discovered += DownloadTask(
                                id = "local_${abs(file.absolutePath.hashCode())}",
                                mediaId = file.name,
                                title = file.nameWithoutExtension,
                                channelName = "ZEUS Local Storage",
                                sourcePlatform = "Downloads/ZEUS",
                                sourceUrl = "",
                                durationText = if (isAudio) "Audio" else "Video",
                                thumbnailResKey = if (isAudio) "music" else "nature",
                                thumbnailUrl = null,
                                formatId = ext,
                                formatLabel = ext.uppercase(Locale.US),
                                formatType = if (isAudio) MediaFormatType.AUDIO else MediaFormatType.VIDEO,
                                extension = ext,
                                totalBytes = file.length(),
                                downloadedBytes = file.length(),
                                progressFloat = 1f,
                                speedBytesPerSec = 0L,
                                etaSeconds = 0L,
                                statusText = "Saved in Downloads/ZEUS",
                                status = DownloadStatus.COMPLETED,
                                createdAtMillis = file.lastModified(),
                                completedAtMillis = file.lastModified(),
                                localFilePath = file.absolutePath,
                                contentUri = null,
                                displayFolderPath = "Downloads/ZEUS/${file.name}"
                            )
                        }
                    }
            }
        }
        discovered
    }

    private fun saveToZeusDownloadsFolder(
        context: Context,
        sourceFile: File,
        extension: String,
        isAudio: Boolean
    ): SavedMediaResult {
        val fileName = sourceFile.name
        val mimeType = when (extension.lowercase(Locale.US)) {
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "webm" -> if (isAudio) "audio/webm" else "video/webm"
            else -> if (isAudio) "audio/*" else "video/mp4"
        }
        val fileSize = sourceFile.length()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/ZEUS")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            val insertedUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Unable to create file in Downloads/ZEUS")

            resolver.openOutputStream(insertedUri)?.use { out ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            } ?: throw IllegalStateException("Unable to write file stream to Downloads/ZEUS")

            val publishValues = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(insertedUri, publishValues, null, null)

            return SavedMediaResult(
                contentUri = insertedUri.toString(),
                localFilePath = null,
                displayFolderPath = "Downloads/ZEUS/$fileName",
                fileSizeBytes = fileSize
            )
        } else {
            val baseDownloads = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?: context.filesDir
            val zeusDir = File(baseDownloads, "ZEUS").apply { mkdirs() }
            val destFile = File(zeusDir, fileName)
            sourceFile.copyTo(destFile, overwrite = true)

            return SavedMediaResult(
                contentUri = null,
                localFilePath = destFile.absolutePath,
                displayFolderPath = "Downloads/ZEUS/$fileName",
                fileSizeBytes = destFile.length()
            )
        }
    }

    private fun buildFormatsFromVideoInfo(
        rawFormats: List<VideoFormat>?,
        durationSeconds: Int
    ): List<MediaFormatOption> {
        val sec = durationSeconds.coerceAtLeast(10).toLong()
        val formats = rawFormats.orEmpty()

        val bestAudioSize = formats
            .filter { it.vcodec == "none" && it.fileSize > 0L }
            .maxOfOrNull { it.fileSize } ?: 0L

        fun audioOption(
            id: String,
            label: String,
            subtitleTag: String,
            ext: String,
            badge: String,
            kbps: Int
        ): MediaFormatOption {
            val estimated = ((kbps.toLong() * 1000L / 8L) * sec).coerceAtLeast(120_000L)
            return MediaFormatOption(
                id = id,
                type = MediaFormatType.AUDIO,
                label = label,
                subtitleTag = subtitleTag,
                extension = ext,
                qualityBadge = badge,
                estimatedSizeBytes = estimated,
                estimatedSizeText = formatBytes(estimated),
                ytdlpFormatSelector = if (ext == "m4a") "bestaudio[ext=m4a]/bestaudio/best" else "bestaudio/best",
                isAudioExtraction = true,
                audioBitrateKbps = kbps
            )
        }

        val audioOptions = listOf(
            audioOption("mp3_70k", "MP3 70K", "Small size · FFmpeg", "mp3", "70K", 70),
            audioOption("mp3_128k", "MP3 128K", "Standard · FFmpeg", "mp3", "128K", 128),
            audioOption("mp3_160k", "MP3 160K", "Balanced HQ · FFmpeg", "mp3", "160K", 160),
            audioOption("mp3_320k", "MP3 320K", "High Quality · FFmpeg", "mp3", "320K", 320),
            audioOption("m4a_128k", "M4A 128K", "Direct AAC · Fast", "m4a", "M4A", 128)
        )

        val standardHeights = listOf(360, 480, 720, 1080)
        val detectedHeights = formats.mapNotNull { fmt ->
            val h = fmt.height
            if (h > 0) h else null
        }.distinct().sorted()

        val targetHeights = if (detectedHeights.isNotEmpty()) {
            val matched = standardHeights.filter { std ->
                detectedHeights.any { it in (std - 60)..(std + 60) }
            }
            val extraHigh = detectedHeights.filter { it >= 1440 }
            (matched + extraHigh).ifEmpty { standardHeights }
        } else {
            standardHeights
        }

        val videoOptions = targetHeights.map { height ->
            val matchingFormat = formats
                .filter { it.height in (height - 60)..(height + 60) && it.vcodec != "none" }
                .maxByOrNull { it.fileSize }

            val estimatedBytes = when {
                matchingFormat != null && matchingFormat.fileSize > 0L ->
                    matchingFormat.fileSize + bestAudioSize
                else -> {
                    val approxKbps = when {
                        height <= 360 -> 620L
                        height <= 480 -> 1150L
                        height <= 720 -> 2400L
                        height <= 1080 -> 4600L
                        else -> 8500L
                    }
                    (approxKbps * 1000L / 8L) * sec
                }
            }

            val (label, subtitle, badge) = when {
                height <= 360 -> Triple("360p MP4", "Fast download", "360p")
                height <= 480 -> Triple("480p MP4", "Standard", "480p")
                height <= 720 -> Triple("720p HD MP4", "Crisp HD", "HD")
                height <= 1080 -> Triple("1080p Full HD MP4", "Full HD", "FHD")
                height <= 1440 -> Triple("1440p 2K MP4", "Quad HD", "2K")
                else -> Triple("2160p 4K MP4", "Ultra HD", "4K")
            }

            MediaFormatOption(
                id = "mp4_${height}p",
                type = MediaFormatType.VIDEO,
                label = label,
                subtitleTag = subtitle,
                extension = "mp4",
                qualityBadge = badge,
                estimatedSizeBytes = estimatedBytes,
                estimatedSizeText = formatBytes(estimatedBytes),
                ytdlpFormatSelector = "bestvideo[height<=${height}][ext=mp4][vcodec^=avc1]+bestaudio[ext=m4a]/bestvideo[height<=${height}][ext=mp4]+bestaudio[ext=m4a]/best[height<=${height}][ext=mp4]/best[height<=${height}]/best",
                isAudioExtraction = false
            )
        }

        return audioOptions + videoOptions
    }

    private fun normalizePlatform(extractorKey: String?, url: String): String {
        val rawKey = extractorKey.orEmpty()
        val key = rawKey.lowercase(Locale.US)
        val lowerUrl = url.lowercase(Locale.US)
        return when {
            key.contains("youtube") || lowerUrl.contains("youtu") -> "YouTube"
            key.contains("vimeo") || lowerUrl.contains("vimeo") -> "Vimeo"
            key.contains("tiktok") || lowerUrl.contains("tiktok") -> "TikTok"
            key.contains("instagram") || lowerUrl.contains("instagram") -> "Instagram"
            key.contains("soundcloud") || lowerUrl.contains("soundcloud") -> "SoundCloud"
            key.contains("twitter") || key.contains("x") -> "X / Twitter"
            key.isNotBlank() -> rawKey.replaceFirstChar { it.titlecase(Locale.US) }
            else -> "Web Media"
        }
    }

    private fun isUrlInput(text: String): Boolean {
        val lower = text.lowercase(Locale.US)
        return lower.startsWith("http://") ||
            lower.startsWith("https://") ||
            lower.contains("youtu.be/") ||
            lower.contains("youtube.com/") ||
            lower.contains("vimeo.com/") ||
            lower.contains("tiktok.com/") ||
            lower.contains("instagram.com/") ||
            lower.contains("soundcloud.com/") ||
            lower.contains("x.com/")
    }

    fun generateFormatsForDuration(durationSeconds: Int): List<MediaFormatOption> =
        buildFormatsFromVideoInfo(rawFormats = null, durationSeconds = durationSeconds)

    private fun builtInCatalog(): List<MediaItem> = listOf(
        MediaItem(
            id = "aqz-KE-bpKQ",
            title = "Big Buck Bunny 60fps 4K — Blender Open Movie Showcase",
            channelName = "Blender Foundation",
            sourcePlatform = "YouTube",
            sourceUrl = "https://www.youtube.com/watch?v=aqz-KE-bpKQ",
            durationText = "10:34",
            durationSeconds = 634,
            viewCountText = "YouTube · Creative Commons",
            category = MediaCategory.TRENDING,
            isHot = true,
            isLive = false,
            thumbnailResKey = "nature",
            formats = generateFormatsForDuration(634)
        ),
        MediaItem(
            id = "eRsGyueVLvQ",
            title = "Sintel — Blender Open Movie Fantasy Short Film (HD)",
            channelName = "Blender Studio",
            sourcePlatform = "YouTube",
            sourceUrl = "https://www.youtube.com/watch?v=eRsGyueVLvQ",
            durationText = "14:48",
            durationSeconds = 888,
            viewCountText = "YouTube · Creative Commons",
            category = MediaCategory.VIDEO,
            isHot = true,
            isLive = false,
            thumbnailResKey = "gaming",
            formats = generateFormatsForDuration(888)
        ),
        MediaItem(
            id = "vimeo_1084537",
            title = "Big Buck Bunny — Vimeo Staff Pick HD Master",
            channelName = "Blender Archive",
            sourcePlatform = "Vimeo",
            sourceUrl = "https://vimeo.com/1084537",
            durationText = "09:56",
            durationSeconds = 596,
            viewCountText = "Vimeo · HD Stream",
            category = MediaCategory.VIDEO,
            isHot = false,
            isLive = false,
            thumbnailResKey = "vlog",
            formats = generateFormatsForDuration(596)
        ),
        MediaItem(
            id = "soundcloud_flickermood",
            title = "Forss — Flickermood (Electronic Chill Master)",
            channelName = "Forss Audio",
            sourcePlatform = "SoundCloud",
            sourceUrl = "https://soundcloud.com/forss/flickermood",
            durationText = "03:32",
            durationSeconds = 212,
            viewCountText = "SoundCloud · Audio",
            category = MediaCategory.MUSIC,
            isHot = true,
            isLive = false,
            thumbnailResKey = "music",
            formats = generateFormatsForDuration(212)
        ),
        MediaItem(
            id = "Y-rmzh0PI3c",
            title = "Cosmos Laundromat — First Cycle 4K Animation",
            channelName = "Blender Institute",
            sourcePlatform = "YouTube",
            sourceUrl = "https://www.youtube.com/watch?v=Y-rmzh0PI3c",
            durationText = "12:10",
            durationSeconds = 730,
            viewCountText = "YouTube · Animation",
            category = MediaCategory.SHORTS,
            isHot = false,
            isLive = false,
            thumbnailResKey = "gaming",
            formats = generateFormatsForDuration(730)
        ),
        MediaItem(
            id = "M7lc1UVf-VE",
            title = "YouTube Developers Live — Player & Media Showcase",
            channelName = "Google Developers",
            sourcePlatform = "YouTube",
            sourceUrl = "https://www.youtube.com/watch?v=M7lc1UVf-VE",
            durationText = "22:18",
            durationSeconds = 1338,
            viewCountText = "YouTube · Tech",
            category = MediaCategory.LIVE,
            isHot = false,
            isLive = true,
            thumbnailResKey = "music",
            formats = generateFormatsForDuration(1338)
        )
    )
}
