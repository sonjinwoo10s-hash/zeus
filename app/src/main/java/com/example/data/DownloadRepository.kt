package com.example.data

import android.content.Context
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.ZeusDatabase
import com.example.model.DownloadTask
import com.example.services.MediaService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class DownloadRepository(
    context: Context,
    private val mediaService: MediaService = MediaService()
) {
    private val appContext = context.applicationContext
    private val dao = ZeusDatabase.getInstance(appContext).downloadTaskDao()
    private val prefsStore = DownloadPreferencesStore(appContext)

    val queueTasksFlow: Flow<List<DownloadTask>> = dao.observeQueueTasks().map { list ->
        list.map { it.toDomain() }
    }

    val completedTasksFlow: Flow<List<DownloadTask>> = dao.observeCompletedTasks().map { list ->
        list.map { it.toDomain() }
    }

    val bookmarkedIdsFlow: Flow<Set<String>> = prefsStore.bookmarkedIdsFlow

    suspend fun initializeAndSyncMediaStore() = withContext(Dispatchers.IO) {
        val legacy = prefsStore.consumeLegacyTasksForRoomMigration()
        if (legacy != null) {
            val allLegacy = (legacy.queueTasks + legacy.completedFiles)
                .map { DownloadTaskEntity.fromDomain(it) }
            if (allLegacy.isNotEmpty()) {
                dao.upsertAll(allLegacy)
            }
        }

        // Only pause interrupted jobs if no foreground service is currently active
        if (!com.example.services.DownloadForegroundService.isRunning) {
            dao.pauseInterruptedDownloads()
        }

        syncDownloadsZeusFolder()
    }

    suspend fun syncDownloadsZeusFolder(): Int = withContext(Dispatchers.IO) {
        val diskFiles = mediaService.scanDownloadsZeusFolder(appContext)
        if (diskFiles.isEmpty()) return@withContext 0

        val existing = dao.getAllTasksOnce()
        val existingByUri = existing.mapNotNull { it.contentUri }.toSet()
        val existingByPath = existing.mapNotNull { it.localFilePath }.toSet()
        val existingByDisplay = existing.map { it.displayFolderPath }.toSet()

        val newlyDiscovered = diskFiles.filter { scanned ->
            val matchedUri = scanned.contentUri != null && existingByUri.contains(scanned.contentUri)
            val matchedPath = scanned.localFilePath != null && existingByPath.contains(scanned.localFilePath)
            val matchedDisplay = existingByDisplay.contains(scanned.displayFolderPath)
            !matchedUri && !matchedPath && !matchedDisplay
        }

        if (newlyDiscovered.isNotEmpty()) {
            dao.upsertAll(newlyDiscovered.map { DownloadTaskEntity.fromDomain(it) })
        }
        newlyDiscovered.size
    }

    suspend fun upsertTask(task: DownloadTask) = withContext(Dispatchers.IO) {
        dao.upsertTask(DownloadTaskEntity.fromDomain(task))
    }

    suspend fun getTaskById(taskId: String): DownloadTask? = withContext(Dispatchers.IO) {
        dao.getTaskById(taskId)?.toDomain()
    }

    suspend fun getAllQueueTasksOnce(): List<DownloadTask> = withContext(Dispatchers.IO) {
        dao.getAllTasksOnce()
            .filter { it.statusName != "COMPLETED" }
            .map { it.toDomain() }
    }

    suspend fun removeTask(taskId: String) = withContext(Dispatchers.IO) {
        dao.deleteById(taskId)
    }

    suspend fun deleteCompletedFile(task: DownloadTask) = withContext(Dispatchers.IO) {
        mediaService.deleteSavedFile(appContext, task)
        dao.deleteById(task.id)
    }

    suspend fun renameCompletedFile(task: DownloadTask, newTitle: String): Result<DownloadTask> =
        withContext(Dispatchers.IO) {
            mediaService.renameSavedFile(appContext, task, newTitle).map { updated ->
                dao.upsertTask(DownloadTaskEntity.fromDomain(updated))
                updated
            }
        }

    suspend fun saveBookmarks(bookmarks: Set<String>) {
        prefsStore.saveBookmarks(bookmarks)
    }
}
