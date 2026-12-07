package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.DownloadStatus
import com.example.model.DownloadTask
import com.example.model.MediaFormatType
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.first

private val Context.snapTubeDataStore: DataStore<Preferences> by preferencesDataStore(name = "snaptube_storage")

data class PersistedSnapTubeState(
    val queueTasks: List<DownloadTask>,
    val completedFiles: List<DownloadTask>,
    val bookmarkedIds: Set<String>
)

class DownloadPreferencesStore(private val context: Context) {

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val taskListType = Types.newParameterizedType(List::class.java, DownloadTask::class.java)
    private val taskListAdapter = moshi.adapter<List<DownloadTask>>(taskListType)

    private val stringSetType = Types.newParameterizedType(List::class.java, String::class.java)
    private val stringListAdapter = moshi.adapter<List<String>>(stringSetType)

    private object Keys {
        val QUEUE_TASKS = stringPreferencesKey("queue_tasks_json")
        val COMPLETED_FILES = stringPreferencesKey("completed_files_json")
        val BOOKMARKED_IDS = stringPreferencesKey("bookmarked_ids_json")
        val SEEDED = booleanPreferencesKey("starter_files_seeded")
    }

    suspend fun loadState(): PersistedSnapTubeState {
        val prefs = context.snapTubeDataStore.data.first()
        val isSeeded = prefs[Keys.SEEDED] ?: false

        if (!isSeeded) {
            val starterCompleted = starterCompletedDownloads()
            val starterBookmarks = setOf("aurora_4k_nordic", "midnight_festival_set")
            saveAll(
                queueTasks = emptyList(),
                completedFiles = starterCompleted,
                bookmarkedIds = starterBookmarks
            )
            context.snapTubeDataStore.edit { it[Keys.SEEDED] = true }
            return PersistedSnapTubeState(
                queueTasks = emptyList(),
                completedFiles = starterCompleted,
                bookmarkedIds = starterBookmarks
            )
        }

        val queue = prefs[Keys.QUEUE_TASKS]?.let { json ->
            runCatching { taskListAdapter.fromJson(json) }.getOrNull()
        }?.map { task ->
            // Resume interrupted active downloads safely as paused or downloading
            if (task.status == DownloadStatus.DOWNLOADING) {
                task.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L)
            } else {
                task
            }
        } ?: emptyList()

        val completed = prefs[Keys.COMPLETED_FILES]?.let { json ->
            runCatching { taskListAdapter.fromJson(json) }.getOrNull()
        } ?: emptyList()

        val bookmarks = prefs[Keys.BOOKMARKED_IDS]?.let { json ->
            runCatching { stringListAdapter.fromJson(json)?.toSet() }.getOrNull()
        } ?: emptySet()

        return PersistedSnapTubeState(
            queueTasks = queue,
            completedFiles = completed,
            bookmarkedIds = bookmarks
        )
    }

    suspend fun saveAll(
        queueTasks: List<DownloadTask>,
        completedFiles: List<DownloadTask>,
        bookmarkedIds: Set<String>
    ) {
        context.snapTubeDataStore.edit { prefs ->
            prefs[Keys.QUEUE_TASKS] = taskListAdapter.toJson(queueTasks)
            prefs[Keys.COMPLETED_FILES] = taskListAdapter.toJson(completedFiles)
            prefs[Keys.BOOKMARKED_IDS] = stringListAdapter.toJson(bookmarkedIds.toList())
        }
    }

    private fun starterCompletedDownloads(): List<DownloadTask> {
        val now = System.currentTimeMillis()
        return listOf(
            DownloadTask(
                id = "starter_video_aurora",
                mediaId = "aurora_4k_nordic",
                title = "Nordic Aurora Borealis & Alpine Peaks — Ultra HD Nature Symphony",
                channelName = "EarthLens Cinema",
                sourcePlatform = "YouTube",
                sourceUrl = "https://youtu.be/aurora-4k-nordic",
                durationText = "04:18",
                thumbnailResKey = "nature",
                formatId = "mp4_720p",
                formatLabel = "720p HD MP4",
                formatType = MediaFormatType.VIDEO,
                extension = "mp4",
                totalBytes = 77_400_000L,
                downloadedBytes = 77_400_000L,
                speedBytesPerSec = 0L,
                status = DownloadStatus.COMPLETED,
                createdAtMillis = now - 3_600_000L,
                completedAtMillis = now - 3_540_000L
            ),
            DownloadTask(
                id = "starter_audio_festival",
                mediaId = "midnight_festival_set",
                title = "Midnight Electric Festival — Live Mainstage Laser & Bass Set",
                channelName = "PulseStage Live",
                sourcePlatform = "YouTube",
                sourceUrl = "https://music.snap/midnight-festival-set",
                durationText = "06:42",
                thumbnailResKey = "music",
                formatId = "mp3_320k",
                formatLabel = "MP3 320K",
                formatType = MediaFormatType.AUDIO,
                extension = "mp3",
                totalBytes = 16_080_000L,
                downloadedBytes = 16_080_000L,
                speedBytesPerSec = 0L,
                status = DownloadStatus.COMPLETED,
                createdAtMillis = now - 7_200_000L,
                completedAtMillis = now - 7_150_000L
            )
        )
    }
}
