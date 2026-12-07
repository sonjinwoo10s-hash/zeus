package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.DownloadPreferencesStore
import com.example.model.DownloadStatus
import com.example.model.DownloadTask
import com.example.model.MainTab
import com.example.model.MediaCategory
import com.example.model.MediaFormatOption
import com.example.model.MediaFormatType
import com.example.model.MediaItem
import com.example.model.SamplePreset
import com.example.services.AppReleaseInfo
import com.example.services.MediaService
import com.example.services.UpdateCheckResult
import com.example.services.UpdateService
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.random.Random

data class MainUiState(
    val isSplashVisible: Boolean = true,
    val splashStatusText: String = "Initializing ZEUS...",
    val splashProgress: Float = 0.25f,
    val currentTab: MainTab = MainTab.DISCOVER,
    val selectedCategory: MediaCategory = MediaCategory.ALL,
    val searchQuery: String = "",
    val isAnalyzingUrl: Boolean = false,
    val catalogItems: List<MediaItem> = emptyList(),
    val visibleItems: List<MediaItem> = emptyList(),
    val bookmarkedIds: Set<String> = emptySet(),
    val samplePresets: List<SamplePreset> = emptyList(),
    val selectedMediaForSheet: MediaItem? = null,
    val downloadQueue: List<DownloadTask> = emptyList(),
    val completedFiles: List<DownloadTask> = emptyList(),
    val myFilesFilter: MediaFormatType = MediaFormatType.VIDEO,
    val previewingFile: DownloadTask? = null,
    val toastMessage: String? = null,
    val emptySearchHint: String? = null,
    val isCheckingForUpdates: Boolean = false,
    val availableUpdate: AppReleaseInfo? = null,
    val showUpdateModal: Boolean = false,
    val showUpdateBanner: Boolean = false,
    val showSettingsDialog: Boolean = false,
    val lastUpdateStatus: String = "Checking..."
) {
    val activeQueueCount: Int
        get() = downloadQueue.count {
            it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED
        }

    val totalQueueBadgeCount: Int
        get() = downloadQueue.size
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val mediaService = MediaService()
    private val updateService = UpdateService()
    private val preferencesStore = DownloadPreferencesStore(application.applicationContext)

    private val _uiState = MutableStateFlow(
        MainUiState(samplePresets = mediaService.samplePresets)
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private var tickerJob: Job? = null
    private var toastDismissJob: Job? = null

    init {
        runStartupSequence()
        startDownloadEngineLoop()
    }

    private fun runStartupSequence() {
        viewModelScope.launch {
            // Stage 1: Initialize ZEUS & persisted storage
            _uiState.update {
                it.copy(
                    isSplashVisible = true,
                    splashStatusText = "Initializing ZEUS...",
                    splashProgress = 0.30f
                )
            }
            val persisted = preferencesStore.loadState()
            delay(450L)

            // Stage 2: Automatic startup update check
            _uiState.update {
                it.copy(
                    splashStatusText = "Checking for updates...",
                    splashProgress = 0.65f,
                    isCheckingForUpdates = true
                )
            }
            val updateResult = updateService.checkForUpdates()
            delay(450L)

            // Stage 3: Load media engine & catalog
            _uiState.update {
                it.copy(
                    splashStatusText = "Loading media engine...",
                    splashProgress = 1.0f
                )
            }
            val catalog = mediaService.fetchDiscoverFeed()
            delay(450L)

            _uiState.update { state ->
                val filtered = filterCatalog(
                    catalog = catalog,
                    category = state.selectedCategory,
                    bookmarks = persisted.bookmarkedIds,
                    query = state.searchQuery
                )
                val (updateInfo, showModal, showBanner, statusNote) = when (updateResult) {
                    is UpdateCheckResult.UpdateAvailable -> {
                        UpdateResolution(
                            release = updateResult.release,
                            showModal = true,
                            showBanner = true,
                            status = "Update ${updateResult.release.latestVersionTag} available"
                        )
                    }
                    is UpdateCheckResult.UpToDate -> {
                        UpdateResolution(
                            release = null,
                            showModal = false,
                            showBanner = false,
                            status = updateResult.note
                        )
                    }
                    is UpdateCheckResult.Error -> {
                        UpdateResolution(
                            release = null,
                            showModal = false,
                            showBanner = false,
                            status = "Offline (${updateResult.currentVersionTag})"
                        )
                    }
                }

                state.copy(
                    isSplashVisible = false,
                    catalogItems = catalog,
                    visibleItems = filtered,
                    downloadQueue = persisted.queueTasks,
                    completedFiles = persisted.completedFiles,
                    bookmarkedIds = persisted.bookmarkedIds,
                    isCheckingForUpdates = false,
                    availableUpdate = updateInfo,
                    showUpdateModal = showModal,
                    showUpdateBanner = showBanner,
                    lastUpdateStatus = statusNote
                )
            }
        }
    }

    private data class UpdateResolution(
        val release: AppReleaseInfo?,
        val showModal: Boolean,
        val showBanner: Boolean,
        val status: String
    )

    fun checkForUpdatesManually() {
        viewModelScope.launch {
            _uiState.update { it.copy(isCheckingForUpdates = true) }
            val result = updateService.checkForUpdates()
            _uiState.update { state ->
                when (result) {
                    is UpdateCheckResult.UpdateAvailable -> {
                        state.copy(
                            isCheckingForUpdates = false,
                            availableUpdate = result.release,
                            showUpdateModal = true,
                            showUpdateBanner = true,
                            showSettingsDialog = false,
                            lastUpdateStatus = "Update ${result.release.latestVersionTag} available"
                        )
                    }
                    is UpdateCheckResult.UpToDate -> {
                        state.copy(
                            isCheckingForUpdates = false,
                            lastUpdateStatus = result.note
                        )
                    }
                    is UpdateCheckResult.Error -> {
                        state.copy(
                            isCheckingForUpdates = false,
                            lastUpdateStatus = "Check failed: ${result.message}"
                        )
                    }
                }
            }
            if (result is UpdateCheckResult.UpToDate) {
                showToast(result.note)
            } else if (result is UpdateCheckResult.Error) {
                showToast("Could not reach update server")
            }
        }
    }

    fun previewUpdateAvailable() {
        val preview = updateService.createPreviewUpdate()
        _uiState.update {
            it.copy(
                availableUpdate = preview,
                showUpdateModal = true,
                showUpdateBanner = true,
                showSettingsDialog = false,
                lastUpdateStatus = "Preview: ${preview.latestVersionTag} available"
            )
        }
    }

    fun openUpdateModal() {
        _uiState.update { it.copy(showUpdateModal = true) }
    }

    fun dismissUpdateModal() {
        _uiState.update { it.copy(showUpdateModal = false) }
    }

    fun dismissUpdateBanner() {
        _uiState.update { it.copy(showUpdateBanner = false) }
    }

    fun openSettingsDialog() {
        _uiState.update { it.copy(showSettingsDialog = true) }
    }

    fun closeSettingsDialog() {
        _uiState.update { it.copy(showSettingsDialog = false) }
    }

    private fun startDownloadEngineLoop() {
        tickerJob?.cancel()
        tickerJob = viewModelScope.launch {
            while (true) {
                delay(250L)
                val currentQueue = _uiState.value.downloadQueue
                val hasActive = currentQueue.any {
                    it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED
                }
                if (!hasActive) continue

                var anyCompletedNow = false
                val newlyCompleted = mutableListOf<DownloadTask>()
                val updatedQueue = mutableListOf<DownloadTask>()

                for (task in currentQueue) {
                    when (task.status) {
                        DownloadStatus.QUEUED -> {
                            updatedQueue.add(
                                task.copy(
                                    status = DownloadStatus.DOWNLOADING,
                                    speedBytesPerSec = randomRealisticSpeed()
                                )
                            )
                        }
                        DownloadStatus.DOWNLOADING -> {
                            val speedBps = randomRealisticSpeed()
                            val baseChunk = (speedBps / 4L)
                            val proportionalFloor = (task.totalBytes / 24L).coerceAtLeast(180_000L)
                            val increment = maxOf(baseChunk, proportionalFloor)
                            val nextBytes = (task.downloadedBytes + increment).coerceAtMost(task.totalBytes)

                            if (nextBytes >= task.totalBytes) {
                                anyCompletedNow = true
                                newlyCompleted.add(
                                    task.copy(
                                        downloadedBytes = task.totalBytes,
                                        speedBytesPerSec = 0L,
                                        status = DownloadStatus.COMPLETED,
                                        completedAtMillis = System.currentTimeMillis()
                                    )
                                )
                            } else {
                                updatedQueue.add(
                                    task.copy(
                                        downloadedBytes = nextBytes,
                                        speedBytesPerSec = speedBps
                                    )
                                )
                            }
                        }
                        else -> updatedQueue.add(task)
                    }
                }

                _uiState.update { state ->
                    val mergedCompleted = if (newlyCompleted.isNotEmpty()) {
                        newlyCompleted + state.completedFiles
                    } else {
                        state.completedFiles
                    }
                    state.copy(
                        downloadQueue = updatedQueue,
                        completedFiles = mergedCompleted
                    )
                }

                if (anyCompletedNow) {
                    val lastTitle = newlyCompleted.firstOrNull()?.title?.take(28) ?: "File"
                    showToast("Downloaded: $lastTitle...")
                }
                persistCurrentState()
            }
        }
    }

    private fun randomRealisticSpeed(): Long {
        val mbPerSec = Random.nextDouble(2.8, 6.2)
        return (mbPerSec * 1024.0 * 1024.0).toLong()
    }

    fun selectTab(tab: MainTab) {
        _uiState.update { it.copy(currentTab = tab) }
    }

    fun selectCategory(category: MediaCategory) {
        _uiState.update { state ->
            val filtered = filterCatalog(
                catalog = state.catalogItems,
                category = category,
                bookmarks = state.bookmarkedIds,
                query = state.searchQuery
            )
            state.copy(
                selectedCategory = category,
                visibleItems = filtered,
                emptySearchHint = null
            )
        }
    }

    fun onSearchQueryChanged(query: String) {
        _uiState.update { state ->
            val filtered = filterCatalog(
                catalog = state.catalogItems,
                category = state.selectedCategory,
                bookmarks = state.bookmarkedIds,
                query = query
            )
            state.copy(
                searchQuery = query,
                visibleItems = filtered,
                emptySearchHint = null
            )
        }
    }

    fun clearSearchQuery() {
        _uiState.update { state ->
            val filtered = filterCatalog(
                catalog = state.catalogItems,
                category = state.selectedCategory,
                bookmarks = state.bookmarkedIds,
                query = ""
            )
            state.copy(
                searchQuery = "",
                visibleItems = filtered,
                emptySearchHint = null
            )
        }
    }

    fun submitSearchOrAnalyzeUrl(inputOverride: String? = null) {
        val query = (inputOverride ?: _uiState.value.searchQuery).trim()
        if (query.isEmpty()) {
            showToast("Enter a keyword or paste a media link")
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    searchQuery = query,
                    isAnalyzingUrl = true,
                    emptySearchHint = null
                )
            }

            val result = mediaService.analyzeUrlOrQuery(
                rawInput = query,
                currentCatalog = _uiState.value.catalogItems
            )

            _uiState.update { state ->
                if (result.isDirectUrlMatch && result.mediaItem != null) {
                    state.copy(
                        isAnalyzingUrl = false,
                        selectedMediaForSheet = result.mediaItem,
                        currentTab = MainTab.DISCOVER
                    )
                } else {
                    state.copy(
                        isAnalyzingUrl = false,
                        visibleItems = result.filteredCatalog,
                        emptySearchHint = result.message
                    )
                }
            }
        }
    }

    fun onPresetClicked(preset: SamplePreset) {
        submitSearchOrAnalyzeUrl(preset.url)
    }

    fun openDownloadSheet(mediaItem: MediaItem) {
        _uiState.update { it.copy(selectedMediaForSheet = mediaItem) }
    }

    fun dismissDownloadSheet() {
        _uiState.update { it.copy(selectedMediaForSheet = null) }
    }

    fun startDownload(mediaItem: MediaItem, format: MediaFormatOption) {
        val now = System.currentTimeMillis()
        val task = DownloadTask(
            id = "dl_${UUID.randomUUID().toString().take(8)}",
            mediaId = mediaItem.id,
            title = mediaItem.title,
            channelName = mediaItem.channelName,
            sourcePlatform = mediaItem.sourcePlatform,
            sourceUrl = mediaItem.sourceUrl,
            durationText = mediaItem.durationText,
            thumbnailResKey = mediaItem.thumbnailResKey,
            thumbnailUrl = mediaItem.thumbnailUrl,
            formatId = format.id,
            formatLabel = format.label,
            formatType = format.type,
            extension = format.extension,
            totalBytes = format.estimatedSizeBytes,
            downloadedBytes = 0L,
            speedBytesPerSec = randomRealisticSpeed(),
            status = DownloadStatus.DOWNLOADING,
            createdAtMillis = now
        )

        _uiState.update { state ->
            state.copy(
                downloadQueue = listOf(task) + state.downloadQueue,
                selectedMediaForSheet = null
            )
        }
        showToast("Start downloading ${format.label}...")
        persistCurrentState()
    }

    fun pauseDownload(taskId: String) {
        _uiState.update { state ->
            state.copy(
                downloadQueue = state.downloadQueue.map { task ->
                    if (task.id == taskId && (task.status == DownloadStatus.DOWNLOADING || task.status == DownloadStatus.QUEUED)) {
                        task.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L)
                    } else {
                        task
                    }
                }
            )
        }
        persistCurrentState()
    }

    fun resumeDownload(taskId: String) {
        _uiState.update { state ->
            state.copy(
                downloadQueue = state.downloadQueue.map { task ->
                    if (task.id == taskId && (task.status == DownloadStatus.PAUSED || task.status == DownloadStatus.FAILED)) {
                        task.copy(
                            status = DownloadStatus.DOWNLOADING,
                            speedBytesPerSec = randomRealisticSpeed(),
                            errorMessage = null
                        )
                    } else {
                        task
                    }
                }
            )
        }
        persistCurrentState()
    }

    fun retryDownload(taskId: String) {
        resumeDownload(taskId)
        showToast("Retrying download...")
    }

    fun cancelDownload(taskId: String) {
        _uiState.update { state ->
            state.copy(
                downloadQueue = state.downloadQueue.filterNot { it.id == taskId }
            )
        }
        showToast("Download canceled")
        persistCurrentState()
    }

    fun pauseAllDownloads() {
        _uiState.update { state ->
            state.copy(
                downloadQueue = state.downloadQueue.map { task ->
                    if (task.status == DownloadStatus.DOWNLOADING || task.status == DownloadStatus.QUEUED) {
                        task.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L)
                    } else {
                        task
                    }
                }
            )
        }
        persistCurrentState()
    }

    fun resumeAllDownloads() {
        _uiState.update { state ->
            state.copy(
                downloadQueue = state.downloadQueue.map { task ->
                    if (task.status == DownloadStatus.PAUSED || task.status == DownloadStatus.FAILED) {
                        task.copy(
                            status = DownloadStatus.DOWNLOADING,
                            speedBytesPerSec = randomRealisticSpeed(),
                            errorMessage = null
                        )
                    } else {
                        task
                    }
                }
            )
        }
        persistCurrentState()
    }

    fun toggleBookmark(mediaId: String) {
        var added = false
        _uiState.update { state ->
            val updatedBookmarks = state.bookmarkedIds.toMutableSet()
            if (updatedBookmarks.contains(mediaId)) {
                updatedBookmarks.remove(mediaId)
            } else {
                updatedBookmarks.add(mediaId)
                added = true
            }
            val filtered = filterCatalog(
                catalog = state.catalogItems,
                category = state.selectedCategory,
                bookmarks = updatedBookmarks,
                query = state.searchQuery
            )
            state.copy(
                bookmarkedIds = updatedBookmarks,
                visibleItems = filtered
            )
        }
        showToast(if (added) "Saved to Bookmarks" else "Removed from Bookmarks")
        persistCurrentState()
    }

    fun selectMyFilesFilter(type: MediaFormatType) {
        _uiState.update { it.copy(myFilesFilter = type) }
    }

    fun deleteCompletedFile(taskId: String) {
        _uiState.update { state ->
            state.copy(
                completedFiles = state.completedFiles.filterNot { it.id == taskId },
                previewingFile = if (state.previewingFile?.id == taskId) null else state.previewingFile
            )
        }
        showToast("Deleted from My Files")
        persistCurrentState()
    }

    fun openFilePreview(task: DownloadTask) {
        _uiState.update { it.copy(previewingFile = task) }
    }

    fun closeFilePreview() {
        _uiState.update { it.copy(previewingFile = null) }
    }

    fun showToast(message: String) {
        toastDismissJob?.cancel()
        _uiState.update { it.copy(toastMessage = message) }
        toastDismissJob = viewModelScope.launch {
            delay(2400L)
            _uiState.update { state ->
                if (state.toastMessage == message) state.copy(toastMessage = null) else state
            }
        }
    }

    private fun persistCurrentState() {
        viewModelScope.launch {
            val state = _uiState.value
            preferencesStore.saveAll(
                queueTasks = state.downloadQueue,
                completedFiles = state.completedFiles,
                bookmarkedIds = state.bookmarkedIds
            )
        }
    }

    private fun filterCatalog(
        catalog: List<MediaItem>,
        category: MediaCategory,
        bookmarks: Set<String>,
        query: String
    ): List<MediaItem> {
        val byCategory = when (category) {
            MediaCategory.ALL -> catalog
            MediaCategory.BOOKMARKS -> catalog.filter { bookmarks.contains(it.id) }
            MediaCategory.TRENDING -> catalog.filter { it.isHot || it.category == MediaCategory.TRENDING }
            else -> catalog.filter { it.category == category }
        }
        val trimmed = query.trim().lowercase()
        if (trimmed.isEmpty() || trimmed.startsWith("http")) return byCategory
        return byCategory.filter {
            it.title.lowercase().contains(trimmed) ||
                it.channelName.lowercase().contains(trimmed) ||
                it.sourcePlatform.lowercase().contains(trimmed)
        }
    }
}
