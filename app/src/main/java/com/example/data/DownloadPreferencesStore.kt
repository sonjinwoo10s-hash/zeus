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
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.zeusDataStore: DataStore<Preferences> by preferencesDataStore(name = "zeus_storage")

data class LegacyDataStoreTasks(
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
        val QUEUE_TASKS = stringPreferencesKey("zeus_queue_tasks_json")
        val COMPLETED_FILES = stringPreferencesKey("zeus_completed_files_json")
        val BOOKMARKED_IDS = stringPreferencesKey("zeus_bookmarked_ids_json")
        val ROOM_MIGRATED = booleanPreferencesKey("zeus_room_migrated_v1")
    }

    val bookmarkedIdsFlow: Flow<Set<String>> = context.zeusDataStore.data.map { prefs ->
        prefs[Keys.BOOKMARKED_IDS]?.let { json ->
            runCatching { stringListAdapter.fromJson(json)?.toSet() }.getOrNull()
        } ?: emptySet()
    }

    suspend fun saveBookmarks(bookmarkedIds: Set<String>) {
        context.zeusDataStore.edit { prefs ->
            prefs[Keys.BOOKMARKED_IDS] = stringListAdapter.toJson(bookmarkedIds.toList())
        }
    }

    suspend fun consumeLegacyTasksForRoomMigration(): LegacyDataStoreTasks? {
        val prefs = context.zeusDataStore.data.first()
        if (prefs[Keys.ROOM_MIGRATED] == true) return null

        val queue = prefs[Keys.QUEUE_TASKS]?.let { json ->
            runCatching { taskListAdapter.fromJson(json) }.getOrNull()
        }?.map { task ->
            if (task.status == DownloadStatus.DOWNLOADING ||
                task.status == DownloadStatus.PROCESSING ||
                task.status == DownloadStatus.QUEUED
            ) {
                task.copy(
                    status = DownloadStatus.PAUSED,
                    speedBytesPerSec = 0L,
                    statusText = "Paused (tap Resume to continue)"
                )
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

        context.zeusDataStore.edit { editPrefs ->
            editPrefs[Keys.ROOM_MIGRATED] = true
            editPrefs.remove(Keys.QUEUE_TASKS)
            editPrefs.remove(Keys.COMPLETED_FILES)
        }

        return LegacyDataStoreTasks(
            queueTasks = queue,
            completedFiles = completed,
            bookmarkedIds = bookmarks
        )
    }
}
