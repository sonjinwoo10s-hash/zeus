package com.example

import com.example.data.local.DownloadTaskEntity
import com.example.model.DownloadStatus
import com.example.model.DownloadTask
import com.example.model.MediaFormatType
import com.example.services.MediaService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleRobolectricTest {

    @Test
    fun `download task progress percentage and fraction are bounded`() {
        val task = DownloadTask(
            id = "test_dl_1",
            mediaId = "aqz-KE-bpKQ",
            title = "Big Buck Bunny",
            channelName = "Blender Foundation",
            sourcePlatform = "YouTube",
            sourceUrl = "https://www.youtube.com/watch?v=aqz-KE-bpKQ",
            durationText = "10:34",
            thumbnailResKey = "nature",
            formatId = "mp4_720p",
            formatLabel = "720p HD MP4",
            formatType = MediaFormatType.VIDEO,
            extension = "mp4",
            totalBytes = 100_000_000L,
            downloadedBytes = 50_000_000L,
            progressFloat = 0.5f,
            speedBytesPerSec = 4_200_000L,
            status = DownloadStatus.DOWNLOADING,
            createdAtMillis = 1_000L
        )

        assertEquals(0.5f, task.progressFraction, 0.001f)
        assertEquals(50, task.progressPercent)
    }

    @Test
    fun `room entity round-trip preserves all DownloadTask fields`() {
        val original = DownloadTask(
            id = "dl_room_42",
            mediaId = "yt_42",
            title = "ZEUS Sample Track",
            channelName = "Forss",
            sourcePlatform = "SoundCloud",
            sourceUrl = "https://soundcloud.com/forss/flickermood",
            durationText = "03:32",
            thumbnailResKey = "music",
            thumbnailUrl = "https://example.com/thumb.jpg",
            formatId = "mp3_320k",
            formatLabel = "MP3 320K",
            formatType = MediaFormatType.AUDIO,
            extension = "mp3",
            ytdlpFormatSelector = "bestaudio/best",
            isAudioExtraction = true,
            audioBitrateKbps = 320,
            totalBytes = 8_480_000L,
            downloadedBytes = 8_480_000L,
            progressFloat = 1f,
            speedBytesPerSec = 0L,
            etaSeconds = 0L,
            statusText = "Saved to Downloads/ZEUS/track.mp3",
            status = DownloadStatus.COMPLETED,
            createdAtMillis = 10_000L,
            completedAtMillis = 20_000L,
            localFilePath = null,
            contentUri = "content://media/external/downloads/42",
            displayFolderPath = "Downloads/ZEUS/track.mp3",
            errorMessage = null,
            retryCount = 1
        )

        val roundTripped = DownloadTaskEntity.fromDomain(original).toDomain()
        assertEquals(original, roundTripped)
    }

    @Test
    fun `extractFirstUrl parses shared URLs cleanly and ignores plain keywords`() {
        val shared = "Check this out https://youtu.be/aqz-KE-bpKQ! #zeus"
        assertEquals("https://youtu.be/aqz-KE-bpKQ", MediaService.extractFirstUrl(shared))
        assertNull(MediaService.extractFirstUrl("lofi chill beats mix"))
    }

    @Test
    fun `retryable network error detector distinguishes timeouts from permanent errors`() {
        assertTrue(MediaService.isRetryableNetworkError(RuntimeException("Connection timed out")))
        assertTrue(MediaService.isRetryableNetworkError(RuntimeException("HTTP Error 503")))
        assertFalse(MediaService.isRetryableNetworkError(RuntimeException("Download canceled by user")))
        assertFalse(MediaService.isRetryableNetworkError(RuntimeException("Private video")))
    }

    @Test
    fun `mediaService maps yt-dlp restricted and unsupported errors clearly`() {
        val privateErr = MediaService.mapYoutubeDlError(RuntimeException("ERROR: Private video. Sign in if you've been granted access"))
        val unsupportedErr = MediaService.mapYoutubeDlError(RuntimeException("ERROR: Unsupported URL: https://example.com"))
        val ageErr = MediaService.mapYoutubeDlError(RuntimeException("Sign in to confirm your age"))

        assertTrue(privateErr.contains("private", ignoreCase = true))
        assertTrue(unsupportedErr.contains("not supported", ignoreCase = true))
        assertTrue(ageErr.contains("age-restricted", ignoreCase = true))
    }

    @Test
    fun `mediaService generates yt-dlp format selectors and FFmpeg audio extraction options`() {
        val service = MediaService()
        val formats = service.generateFormatsForDuration(300)

        val mp3 = formats.first { it.id == "mp3_320k" }
        val hdMp4 = formats.first { it.id == "mp4_720p" }

        assertTrue(mp3.isAudioExtraction)
        assertEquals(320, mp3.audioBitrateKbps)
        assertTrue(hdMp4.ytdlpFormatSelector.contains("height<=720"))
        assertTrue(hdMp4.ytdlpFormatSelector.contains("vcodec^=avc1"))

        val m4a = formats.first { it.id == "m4a_128k" }
        assertTrue(m4a.ytdlpFormatSelector.contains("bestaudio[ext=m4a]"))
    }

    @Test
    fun `metadata request sets no-playlist, skip unneeded metadata, and socket timeout`() {
        val request = MediaService.buildMetadataRequest("https://www.youtube.com/watch?v=aqz-KE-bpKQ")
        assertTrue(request.hasOption("--no-playlist"))
        assertTrue(request.hasOption("--skip-download"))
        assertTrue(request.hasOption("--no-write-subs"))
        assertTrue(request.hasOption("--no-write-auto-subs"))
        assertTrue(request.hasOption("--no-write-comments"))
        assertTrue(request.hasOption("--no-check-formats"))
        assertEquals("10", request.getOption("--socket-timeout"))
        assertEquals("2", request.getOption("--retries"))
    }

    @Test
    fun `in-memory metadata cache serves hits within TTL and expires stale entries`() {
        MediaService.clearMetadataCache()
        val service = MediaService()
        val item = service.fetchDiscoverFeed().first()
        val t0 = 1_000_000L

        MediaService.putCachedMediaInfo(item.sourceUrl, item, timestampMillis = t0)
        assertEquals(item, MediaService.getCachedMediaInfo(item.sourceUrl, nowMillis = t0 + 60_000L))
        assertNull(MediaService.getCachedMediaInfo(item.sourceUrl, nowMillis = t0 + 11 * 60_000L))

        MediaService.putCachedMediaInfo(item.sourceUrl, item, timestampMillis = t0)
        MediaService.clearMetadataCache()
        assertNull(MediaService.getCachedMediaInfo(item.sourceUrl, nowMillis = t0 + 1_000L))
    }
}
