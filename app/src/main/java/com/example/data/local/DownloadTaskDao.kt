package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadTaskDao {

    @Query("SELECT * FROM download_tasks WHERE statusName != 'COMPLETED' ORDER BY createdAtMillis DESC")
    fun observeQueueTasks(): Flow<List<DownloadTaskEntity>>

    @Query("SELECT * FROM download_tasks WHERE statusName = 'COMPLETED' ORDER BY COALESCE(completedAtMillis, createdAtMillis) DESC")
    fun observeCompletedTasks(): Flow<List<DownloadTaskEntity>>

    @Query("SELECT * FROM download_tasks")
    suspend fun getAllTasksOnce(): List<DownloadTaskEntity>

    @Query("SELECT * FROM download_tasks WHERE id = :taskId LIMIT 1")
    suspend fun getTaskById(taskId: String): DownloadTaskEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTask(entity: DownloadTaskEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<DownloadTaskEntity>)

    @Query("DELETE FROM download_tasks WHERE id = :taskId")
    suspend fun deleteById(taskId: String)

    @Query(
        """
        UPDATE download_tasks 
        SET statusName = 'PAUSED', 
            speedBytesPerSec = 0, 
            statusText = 'Paused (tap Resume to continue)' 
        WHERE statusName IN ('DOWNLOADING', 'PROCESSING', 'QUEUED')
        """
    )
    suspend fun pauseInterruptedDownloads()
}
