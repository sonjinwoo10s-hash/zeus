package com.example.services

import com.example.model.MediaAnalyzeResult
import com.example.model.MediaCategory
import com.example.model.MediaFormatOption
import com.example.model.MediaFormatType
import com.example.model.MediaItem
import com.example.model.SamplePreset
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Query
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Retrofit contract for connecting a live media extraction backend.
 * Leave [MediaService.API_BASE_URL] empty ("") to use the built-in offline engine out of the box,
 * or set it to your backend base URL (e.g., "https://api.yourdomain.com/") to enable live extraction.
 */
interface MediaBackendApi {
    @GET("api/discover")
    suspend fun getDiscoverFeed(): List<MediaItem>

    @GET("api/analyze")
    suspend fun analyzeUrl(@Query("url") url: String): MediaItem
}

class MediaService {

    companion object {
        /**
         * Set this to a valid HTTP/HTTPS endpoint ending with '/' to connect a live media API.
         * When blank, MediaService operates seamlessly with local catalog & intelligent URL parsing.
         */
        const val API_BASE_URL: String = ""

        fun formatBytes(bytes: Long): String {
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

        fun formatEta(remainingBytes: Long, speedBytesPerSec: Long): String {
            if (remainingBytes <= 0L || speedBytesPerSec <= 0L) return "Calculating..."
            val seconds = (remainingBytes / speedBytesPerSec).coerceAtLeast(1L)
            return when {
                seconds < 60 -> "${seconds}s left"
                seconds < 3600 -> "${seconds / 60}m ${seconds % 60}s left"
                else -> "${seconds / 3600}h ${(seconds % 3600) / 60}m left"
            }
        }
    }

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val backendApi: MediaBackendApi? by lazy {
        if (API_BASE_URL.isBlank()) {
            null
        } else {
            val client = OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .build()
            Retrofit.Builder()
                .baseUrl(API_BASE_URL)
                .client(client)
                .addConverterFactory(MoshiConverterFactory.create(moshi))
                .build()
                .create(MediaBackendApi::class.java)
        }
    }

    val samplePresets: List<SamplePreset> = listOf(
        SamplePreset(
            id = "preset_1",
            label = "Aurora 4K HDR",
            url = "https://youtu.be/aurora-4k-nordic",
            platform = "YouTube"
        ),
        SamplePreset(
            id = "preset_2",
            label = "Festival Live Mix",
            url = "https://music.snap/midnight-festival-set",
            platform = "Music"
        ),
        SamplePreset(
            id = "preset_3",
            label = "Cyber Drift Shorts",
            url = "https://shorts.snap/neon-rain-drift",
            platform = "Shorts"
        ),
        SamplePreset(
            id = "preset_4",
            label = "Tokyo Rooftop Vlog",
            url = "https://vimeo.com/tokyo-golden-hour",
            platform = "Vimeo"
        )
    )

    suspend fun fetchDiscoverFeed(): List<MediaItem> {
        backendApi?.let { api ->
            runCatching { return api.getDiscoverFeed() }
        }
        return builtInCatalog()
    }

    suspend fun analyzeUrlOrQuery(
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

        val looksLikeUrl = isUrlInput(trimmed)
        if (looksLikeUrl) {
            delay(380) // Smooth realistic extraction feedback

            backendApi?.let { api ->
                runCatching {
                    val remoteItem = api.analyzeUrl(trimmed)
                    return MediaAnalyzeResult(
                        mediaItem = remoteItem,
                        filteredCatalog = currentCatalog,
                        isDirectUrlMatch = true
                    )
                }
            }

            // Match existing catalog URL first if it's one of the presets or feed links
            val normalized = trimmed.lowercase(Locale.US)
            val matched = currentCatalog.firstOrNull {
                it.sourceUrl.equals(trimmed, ignoreCase = true) ||
                    normalized.contains(it.id) ||
                    (normalized.contains("aurora") && it.id.contains("aurora")) ||
                    (normalized.contains("festival") && it.id.contains("festival")) ||
                    (normalized.contains("drift") && it.id.contains("cyber")) ||
                    (normalized.contains("tokyo") && it.id.contains("tokyo"))
            }

            val resolvedItem = matched ?: buildCustomMediaFromUrl(trimmed)
            return MediaAnalyzeResult(
                mediaItem = resolvedItem,
                filteredCatalog = currentCatalog,
                isDirectUrlMatch = true
            )
        }

        // Otherwise filter the discover catalog by keyword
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
            message = if (filtered.isEmpty()) "No matches for \"$trimmed\". Paste any link to analyze." else null
        )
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
            lower.contains("music.snap/") ||
            lower.contains("shorts.snap/")
    }

    private fun buildCustomMediaFromUrl(url: String): MediaItem {
        val lower = url.lowercase(Locale.US)
        val platform = when {
            lower.contains("youtu") -> "YouTube"
            lower.contains("vimeo") -> "Vimeo"
            lower.contains("tiktok") || lower.contains("shorts") -> "TikTok"
            lower.contains("instagram") -> "Instagram"
            lower.contains("soundcloud") || lower.contains("music") -> "SoundCloud"
            else -> "Web Media"
        }

        val slug = url.substringAfterLast("/", "featured-stream")
            .substringBefore("?")
            .replace("-", " ")
            .replace("_", " ")
            .trim()
            .ifBlank { "Featured Stream" }
            .split(" ")
            .joinToString(" ") { word ->
                word.replaceFirstChar { c -> c.titlecase(Locale.US) }
            }

        val hash = abs(url.hashCode())
        val durationSec = 195 + (hash % 320)
        val mins = durationSec / 60
        val secs = durationSec % 60
        val durationText = String.format(Locale.US, "%02d:%02d", mins, secs)

        val thumbKey = when (platform) {
            "SoundCloud" -> "music"
            "TikTok" -> "gaming"
            "Vimeo" -> "vlog"
            else -> listOf("nature", "music", "gaming", "vlog")[hash % 4]
        }

        return MediaItem(
            id = "url_${hash}",
            title = "$slug — Full HD Stream",
            channelName = "$platform Creator Studio",
            sourcePlatform = platform,
            sourceUrl = url,
            durationText = durationText,
            durationSeconds = durationSec,
            viewCountText = "${120 + (hash % 850)}K views",
            category = if (platform == "SoundCloud") MediaCategory.MUSIC else MediaCategory.VIDEO,
            isHot = true,
            isLive = false,
            thumbnailResKey = thumbKey,
            formats = generateFormatsForDuration(durationSec)
        )
    }

    fun generateFormatsForDuration(durationSeconds: Int): List<MediaFormatOption> {
        val sec = durationSeconds.coerceAtLeast(30).toLong()

        fun buildAudio(
            id: String,
            label: String,
            subtitleTag: String,
            ext: String,
            badge: String,
            kbps: Long
        ): MediaFormatOption {
            val bytes = (kbps * 1000L / 8L) * sec
            return MediaFormatOption(
                id = id,
                type = MediaFormatType.AUDIO,
                label = label,
                subtitleTag = subtitleTag,
                extension = ext,
                qualityBadge = badge,
                estimatedSizeBytes = bytes,
                estimatedSizeText = formatBytes(bytes)
            )
        }

        fun buildVideo(
            id: String,
            label: String,
            subtitleTag: String,
            badge: String,
            kbps: Long
        ): MediaFormatOption {
            val bytes = (kbps * 1000L / 8L) * sec
            return MediaFormatOption(
                id = id,
                type = MediaFormatType.VIDEO,
                label = label,
                subtitleTag = subtitleTag,
                extension = "mp4",
                qualityBadge = badge,
                estimatedSizeBytes = bytes,
                estimatedSizeText = formatBytes(bytes)
            )
        }

        return listOf(
            // MUSIC (Audio) Section
            buildAudio("mp3_70k", "MP3 70K", "Small size", "mp3", "70K", 70),
            buildAudio("mp3_128k", "MP3 128K", "Standard", "mp3", "128K", 128),
            buildAudio("mp3_160k", "MP3 160K", "Balanced HQ", "mp3", "160K", 160),
            buildAudio("mp3_320k", "MP3 320K", "High Quality", "mp3", "320K", 320),
            buildAudio("m4a_128k", "M4A 128K", "AAC Audio", "m4a", "M4A", 132),
            // VIDEO Section
            buildVideo("mp4_360p", "360p MP4", "Fast download", "360p", 620),
            buildVideo("mp4_480p", "480p MP4", "Standard", "480p", 1150),
            buildVideo("mp4_720p", "720p HD MP4", "Crisp HD", "HD", 2400),
            buildVideo("mp4_1080p", "1080p Full HD MP4", "Full HD", "FHD", 4600)
        )
    }

    private fun builtInCatalog(): List<MediaItem> = listOf(
        MediaItem(
            id = "midnight_festival_set",
            title = "Midnight Electric Festival — Live Mainstage Laser & Bass Set (4K)",
            channelName = "PulseStage Live",
            sourcePlatform = "YouTube",
            sourceUrl = "https://music.snap/midnight-festival-set",
            durationText = "06:42",
            durationSeconds = 402,
            viewCountText = "3.8M views",
            category = MediaCategory.MUSIC,
            isHot = true,
            isLive = false,
            thumbnailResKey = "music",
            formats = generateFormatsForDuration(402)
        ),
        MediaItem(
            id = "aurora_4k_nordic",
            title = "Nordic Aurora Borealis & Alpine Peaks — Ultra HD Nature Symphony",
            channelName = "EarthLens Cinema",
            sourcePlatform = "YouTube",
            sourceUrl = "https://youtu.be/aurora-4k-nordic",
            durationText = "04:18",
            durationSeconds = 258,
            viewCountText = "5.1M views",
            category = MediaCategory.TRENDING,
            isHot = true,
            isLive = false,
            thumbnailResKey = "nature",
            formats = generateFormatsForDuration(258)
        ),
        MediaItem(
            id = "cyber_drift_neon",
            title = "Cyberpunk Neo-Tokyo Midnight Rain Drift — 60FPS Raytracing Showcase",
            channelName = "ApexVelocity",
            sourcePlatform = "Shorts",
            sourceUrl = "https://shorts.snap/neon-rain-drift",
            durationText = "01:24",
            durationSeconds = 84,
            viewCountText = "1.9M views",
            category = MediaCategory.SHORTS,
            isHot = true,
            isLive = false,
            thumbnailResKey = "gaming",
            formats = generateFormatsForDuration(84)
        ),
        MediaItem(
            id = "tokyo_golden_hour",
            title = "Golden Hour Over Tokyo Skyline — Cinematic Travel Diary & Lo-Fi",
            channelName = "Kaito Wanders",
            sourcePlatform = "Vimeo",
            sourceUrl = "https://vimeo.com/tokyo-golden-hour",
            durationText = "08:15",
            durationSeconds = 495,
            viewCountText = "920K views",
            category = MediaCategory.VIDEO,
            isHot = false,
            isLive = false,
            thumbnailResKey = "vlog",
            formats = generateFormatsForDuration(495)
        ),
        MediaItem(
            id = "synth_afterhours_live",
            title = "Afterhours Synthwave Radio — 24/7 Chill Beats & Bass Stream",
            channelName = "VelvetFreq FM",
            sourcePlatform = "SoundCloud",
            sourceUrl = "https://soundcloud.com/velvetfreq/afterhours-live",
            durationText = "11:30",
            durationSeconds = 690,
            viewCountText = "48K watching",
            category = MediaCategory.LIVE,
            isHot = false,
            isLive = true,
            thumbnailResKey = "music",
            formats = generateFormatsForDuration(690)
        ),
        MediaItem(
            id = "glacier_timelapse_hdr",
            title = "Glacial Lake Reflections at Twilight — 8K Dolby Atmos Soundscape",
            channelName = "Nordic Horizon",
            sourcePlatform = "YouTube",
            sourceUrl = "https://youtu.be/glacier-twilight-8k",
            durationText = "05:09",
            durationSeconds = 309,
            viewCountText = "1.4M views",
            category = MediaCategory.VIDEO,
            isHot = false,
            isLive = false,
            thumbnailResKey = "nature",
            formats = generateFormatsForDuration(309)
        ),
        MediaItem(
            id = "neon_circuit_ost",
            title = "Neon Circuit Official Soundtrack — Bass Boosted Studio Master",
            channelName = "HyperSynth Audio",
            sourcePlatform = "SoundCloud",
            sourceUrl = "https://soundcloud.com/hypersynth/neon-circuit",
            durationText = "03:48",
            durationSeconds = 228,
            viewCountText = "2.2M plays",
            category = MediaCategory.MUSIC,
            isHot = true,
            isLive = false,
            thumbnailResKey = "gaming",
            formats = generateFormatsForDuration(228)
        ),
        MediaItem(
            id = "rooftop_sessions_live",
            title = "Sunset Rooftop Acoustic & Electronic Live Session — Shibuya",
            channelName = "Horizon Sessions",
            sourcePlatform = "YouTube",
            sourceUrl = "https://youtu.be/shibuya-rooftop-live",
            durationText = "07:05",
            durationSeconds = 425,
            viewCountText = "760K views",
            category = MediaCategory.LIVE,
            isHot = false,
            isLive = true,
            thumbnailResKey = "vlog",
            formats = generateFormatsForDuration(425)
        )
    )
}
