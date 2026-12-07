package com.example.services

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.DownloadRepository
import com.example.model.DownloadStatus
import com.example.model.DownloadTask
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap

class DownloadActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val taskId = intent.getStringExtra(DownloadForegroundService.EXTRA_TASK_ID)
        val serviceIntent = Intent(context, DownloadForegroundService::class.java).apply {
            this.action = action
            if (taskId != null) putExtra(DownloadForegroundService.EXTRA_TASK_ID, taskId)
        }
        ContextCompat.startForegroundService(context, serviceIntent)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class DownloadForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dbWriteDispatcher = Dispatchers.IO.limitedParallelism(1)
    private lateinit var repository: DownloadRepository
    private val mediaService = MediaService()
    private val downloadSemaphore = Semaphore(MAX_CONCURRENT_DOWNLOADS)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeTasksSnapshot = ConcurrentHashMap<String, DownloadTask>()
    private val canceledOrPausedIds = ConcurrentHashMap.newKeySet<String>()
    private var lastNotificationUpdateMs = 0L
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        repository = DownloadRepository(applicationContext, mediaService)
        createNotificationChannels()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureForegroundNotification()

        val action = intent?.action
        val taskId = intent?.getStringExtra(EXTRA_TASK_ID)

        when (action) {
            ACTION_START_TASK, ACTION_RESUME_TASK -> {
                if (taskId != null) {
                    canceledOrPausedIds.remove(taskId)
                    startOrResumeTaskById(taskId)
                }
            }
            ACTION_PAUSE_TASK -> {
                if (taskId != null) pauseTask(taskId)
            }
            ACTION_CANCEL_TASK -> {
                if (taskId != null) cancelTask(taskId)
            }
            ACTION_PAUSE_ALL -> pauseAllTasks()
            ACTION_RESUME_ALL -> resumeAllTasks()
        }

        return START_NOT_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        releaseWakeLock()
        activeJobs.values.forEach { it.cancel() }
        activeJobs.clear()
        activeTasksSnapshot.clear()
        _liveProgressMap.value = emptyMap()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun acquireWakeLockIfNeeded() {
        if (wakeLock?.isHeld == true) return
        runCatching {
            val pm = getSystemService(PowerManager::class.java) ?: return
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ZEUS:DownloadEngineLock").apply {
                setReferenceCounted(false)
                acquire(30 * 60 * 1000L)
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            wakeLock?.let { if (it.isHeld) it.release() }
        }
        wakeLock = null
    }

    private fun publishLiveSnapshot() {
        _liveProgressMap.value = activeTasksSnapshot.toMap()
    }

    private fun startOrResumeTaskById(taskId: String) {
        if (activeJobs[taskId]?.isActive == true) return
        acquireWakeLockIfNeeded()

        val job = serviceScope.launch {
            val initialTask = repository.getTaskById(taskId) ?: return@launch
            if (initialTask.status == DownloadStatus.COMPLETED) return@launch

            val queued = initialTask.copy(
                status = DownloadStatus.QUEUED,
                speedBytesPerSec = 0L,
                statusText = "Queued in background...",
                errorMessage = null
            )
            activeTasksSnapshot[taskId] = queued
            publishLiveSnapshot()
            repository.upsertTask(queued)
            updateNotificationNow()

            downloadSemaphore.withPermit {
                if (canceledOrPausedIds.contains(taskId)) return@withPermit

                val running = (repository.getTaskById(taskId) ?: queued).copy(
                    status = DownloadStatus.DOWNLOADING,
                    statusText = "Connecting yt-dlp..."
                )
                activeTasksSnapshot[taskId] = running
                publishLiveSnapshot()
                repository.upsertTask(running)
                updateNotificationNow()

                var lastDbPersistMs = 0L
                val result = mediaService.executeDownload(
                    context = applicationContext,
                    task = running,
                    isCanceledOrPaused = { canceledOrPausedIds.contains(taskId) },
                    onProgress = { update ->
                        if (canceledOrPausedIds.contains(taskId)) return@executeDownload
                        val current = activeTasksSnapshot[taskId] ?: running
                        val updated = current.copy(
                            progressFloat = update.progressFraction,
                            downloadedBytes = update.downloadedBytes,
                            totalBytes = if (update.totalBytes > 0L) update.totalBytes else current.totalBytes,
                            speedBytesPerSec = update.speedBytesPerSec,
                            etaSeconds = update.etaSeconds,
                            status = update.status,
                            statusText = update.statusText
                        )
                        activeTasksSnapshot[taskId] = updated
                        publishLiveSnapshot()

                        val now = System.currentTimeMillis()
                        if (now - lastDbPersistMs >= DB_PERSIST_THROTTLE_MS || update.status != current.status) {
                            lastDbPersistMs = now
                            serviceScope.launch(dbWriteDispatcher) {
                                if (!canceledOrPausedIds.contains(taskId)) {
                                    repository.upsertTask(updated)
                                }
                            }
                        }
                        updateNotificationThrottled()
                    }
                )

                activeTasksSnapshot.remove(taskId)
                publishLiveSnapshot()

                result.onSuccess { saved ->
                    val latest = repository.getTaskById(taskId) ?: running
                    val completed = latest.copy(
                        status = DownloadStatus.COMPLETED,
                        progressFloat = 1f,
                        downloadedBytes = saved.fileSizeBytes,
                        totalBytes = saved.fileSizeBytes,
                        speedBytesPerSec = 0L,
                        etaSeconds = 0L,
                        statusText = "Saved to ${saved.displayFolderPath}",
                        completedAtMillis = System.currentTimeMillis(),
                        contentUri = saved.contentUri,
                        localFilePath = saved.localFilePath,
                        displayFolderPath = saved.displayFolderPath,
                        errorMessage = null
                    )
                    repository.upsertTask(completed)
                    postCompletionNotification(completed)
                    _toastEvents.tryEmit("Saved to Downloads/ZEUS")
                }.onFailure { throwable ->
                    if (!canceledOrPausedIds.contains(taskId) && throwable !is CancellationException) {
                        val friendly = MediaService.mapYoutubeDlError(throwable)
                        val latest = repository.getTaskById(taskId) ?: running
                        if (latest.status != DownloadStatus.PAUSED) {
                            repository.upsertTask(
                                latest.copy(
                                    status = DownloadStatus.FAILED,
                                    speedBytesPerSec = 0L,
                                    statusText = "Failed",
                                    errorMessage = friendly
                                )
                            )
                            _toastEvents.tryEmit(friendly)
                        }
                    }
                }
            }
        }

        activeJobs[taskId] = job
        job.invokeOnCompletion {
            activeJobs.remove(taskId)
            activeTasksSnapshot.remove(taskId)
            publishLiveSnapshot()
            checkStopServiceIfIdle()
        }
    }

    private fun pauseTask(taskId: String) {
        canceledOrPausedIds.add(taskId)
        mediaService.cancelDownloadProcess(taskId)
        activeJobs.remove(taskId)?.cancel()
        activeTasksSnapshot.remove(taskId)
        publishLiveSnapshot()
        serviceScope.launch(dbWriteDispatcher) {
            repository.getTaskById(taskId)?.let { task ->
                if (task.status != DownloadStatus.COMPLETED) {
                    repository.upsertTask(
                        task.copy(
                            status = DownloadStatus.PAUSED,
                            speedBytesPerSec = 0L,
                            statusText = "Paused"
                        )
                    )
                }
            }
            checkStopServiceIfIdle()
        }
    }

    private fun cancelTask(taskId: String) {
        canceledOrPausedIds.add(taskId)
        mediaService.cancelDownloadProcess(taskId)
        activeJobs.remove(taskId)?.cancel()
        activeTasksSnapshot.remove(taskId)
        publishLiveSnapshot()
        serviceScope.launch(dbWriteDispatcher) {
            mediaService.deleteStagingDirForTask(applicationContext, taskId)
            repository.removeTask(taskId)
            _toastEvents.tryEmit("Download canceled")
            checkStopServiceIfIdle()
        }
    }

    private fun pauseAllTasks() {
        val currentIds = activeJobs.keys.toList()
        currentIds.forEach { id ->
            canceledOrPausedIds.add(id)
            mediaService.cancelDownloadProcess(id)
            activeJobs.remove(id)?.cancel()
            activeTasksSnapshot.remove(id)
        }
        publishLiveSnapshot()
        serviceScope.launch(dbWriteDispatcher) {
            repository.getAllQueueTasksOnce().forEach { task ->
                if (task.status == DownloadStatus.DOWNLOADING ||
                    task.status == DownloadStatus.PROCESSING ||
                    task.status == DownloadStatus.QUEUED
                ) {
                    repository.upsertTask(
                        task.copy(
                            status = DownloadStatus.PAUSED,
                            speedBytesPerSec = 0L,
                            statusText = "Paused"
                        )
                    )
                }
            }
            checkStopServiceIfIdle()
        }
    }

    private fun resumeAllTasks() {
        serviceScope.launch {
            repository.getAllQueueTasksOnce().forEach { task ->
                if (task.status == DownloadStatus.PAUSED || task.status == DownloadStatus.FAILED) {
                    canceledOrPausedIds.remove(task.id)
                    startOrResumeTaskById(task.id)
                }
            }
        }
    }

    private fun checkStopServiceIfIdle() {
        if (activeJobs.isEmpty()) {
            releaseWakeLock()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        } else {
            updateNotificationNow()
        }
    }

    private fun ensureForegroundNotification() {
        val notification = buildProgressNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_PROGRESS_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_PROGRESS_ID, notification)
        }
    }

    private fun updateNotificationThrottled() {
        val now = System.currentTimeMillis()
        if (now - lastNotificationUpdateMs >= 650L) {
            lastNotificationUpdateMs = now
            updateNotificationNow()
        }
    }

    private fun updateNotificationNow() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_PROGRESS_ID, buildProgressNotification())
    }

    private fun buildProgressNotification(): Notification {
        val tasks = activeTasksSnapshot.values.toList()
        val primary = tasks.firstOrNull {
            it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.PROCESSING
        } ?: tasks.firstOrNull()

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPEN_DOWNLOADS_TAB, true)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_zeus_notification)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setColor(0xFFFFC107.toInt())
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)

        if (primary != null) {
            val activeCount = tasks.size
            val titlePrefix = if (activeCount > 1) "($activeCount active) " else ""
            val speedLabel = if (primary.speedBytesPerSec > 0L) {
                MediaService.formatSpeed(primary.speedBytesPerSec)
            } else {
                primary.statusText
            }
            val etaLabel = if (primary.etaSeconds > 0L) {
                " · ${MediaService.formatEta(primary.etaSeconds)}"
            } else {
                ""
            }
            builder.setContentTitle("$titlePrefix${primary.title}")
            builder.setContentText("$speedLabel$etaLabel")
            builder.setSubText("${primary.progressPercent}% · ${primary.formatLabel}")
            val indeterminate = primary.status == DownloadStatus.PROCESSING || primary.progressPercent == 0
            builder.setProgress(100, primary.progressPercent, indeterminate)

            val pauseIntent = PendingIntent.getBroadcast(
                this,
                primary.id.hashCode(),
                Intent(this, DownloadActionReceiver::class.java).apply {
                    action = ACTION_PAUSE_TASK
                    putExtra(EXTRA_TASK_ID, primary.id)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val cancelIntent = PendingIntent.getBroadcast(
                this,
                primary.id.hashCode() + 1,
                Intent(this, DownloadActionReceiver::class.java).apply {
                    action = ACTION_CANCEL_TASK
                    putExtra(EXTRA_TASK_ID, primary.id)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, "Pause", pauseIntent)
            builder.addAction(0, "Cancel", cancelIntent)
        } else {
            builder.setContentTitle("ZEUS Media Engine")
            builder.setContentText("Preparing background download...")
            builder.setProgress(100, 0, true)
        }

        return builder.build()
    }

    private fun postCompletionNotification(task: DownloadTask) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val openFilesIntent = PendingIntent.getActivity(
            this,
            task.id.hashCode(),
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPEN_MY_FILES_TAB, true)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_COMPLETED)
            .setSmallIcon(R.drawable.ic_zeus_notification)
            .setContentTitle("Download complete")
            .setContentText("${task.title} (${task.formatLabel}) saved to Downloads/ZEUS")
            .setColor(0xFFFFC107.toInt())
            .setAutoCancel(true)
            .setContentIntent(openFilesIntent)
            .build()

        manager.notify(task.id.hashCode(), notification)
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            val progressChannel = NotificationChannel(
                CHANNEL_DOWNLOADS,
                "Active Downloads",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Live progress, speed, and controls for active ZEUS downloads"
            }
            val completedChannel = NotificationChannel(
                CHANNEL_COMPLETED,
                "Completed Downloads",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Notifications when media finishes saving to Downloads/ZEUS"
            }
            manager.createNotificationChannel(progressChannel)
            manager.createNotificationChannel(completedChannel)
        }
    }

    companion object {
        private const val MAX_CONCURRENT_DOWNLOADS = 2
        private const val DB_PERSIST_THROTTLE_MS = 950L
        private const val CHANNEL_DOWNLOADS = "zeus_downloads"
        private const val CHANNEL_COMPLETED = "zeus_completed"
        private const val NOTIFICATION_PROGRESS_ID = 4101

        const val EXTRA_TASK_ID = "extra_task_id"
        const val EXTRA_OPEN_DOWNLOADS_TAB = "extra_open_downloads_tab"
        const val EXTRA_OPEN_MY_FILES_TAB = "extra_open_my_files_tab"

        const val ACTION_START_TASK = "com.example.zeus.action.START_TASK"
        const val ACTION_PAUSE_TASK = "com.example.zeus.action.PAUSE_TASK"
        const val ACTION_RESUME_TASK = "com.example.zeus.action.RESUME_TASK"
        const val ACTION_CANCEL_TASK = "com.example.zeus.action.CANCEL_TASK"
        const val ACTION_PAUSE_ALL = "com.example.zeus.action.PAUSE_ALL"
        const val ACTION_RESUME_ALL = "com.example.zeus.action.RESUME_ALL"

        @Volatile
        var isRunning: Boolean = false
            private set

        private val _liveProgressMap = MutableStateFlow<Map<String, DownloadTask>>(emptyMap())
        val liveProgressMap: StateFlow<Map<String, DownloadTask>> = _liveProgressMap.asStateFlow()

        private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 16)
        val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

        fun startTask(context: Context, taskId: String) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_START_TASK
                putExtra(EXTRA_TASK_ID, taskId)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun pauseTask(context: Context, taskId: String) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_PAUSE_TASK
                putExtra(EXTRA_TASK_ID, taskId)
            }
            if (isRunning) context.startService(intent)
        }

        fun resumeTask(context: Context, taskId: String) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_RESUME_TASK
                putExtra(EXTRA_TASK_ID, taskId)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun cancelTask(context: Context, taskId: String) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_CANCEL_TASK
                putExtra(EXTRA_TASK_ID, taskId)
            }
            if (isRunning) context.startService(intent)
        }

        fun pauseAll(context: Context) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_PAUSE_ALL
            }
            if (isRunning) context.startService(intent)
        }

        fun resumeAll(context: Context) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_RESUME_ALL
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
