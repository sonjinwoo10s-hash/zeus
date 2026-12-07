package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.EngineInitState
import com.example.ZeusApplication
import com.example.data.DownloadRepository
import com.example.model.DownloadStatus
import com.example.model.DownloadTask
import com.example.model.MainTab
import com.example.model.MediaCategory
import com.example.model.MediaFormatOption
import com.example.model.MediaItem
import com.example.model.MyFilesFilter
import com.example.model.SamplePreset
import com.example.services.AppReleaseInfo
import com.example.services.DownloadForegroundService
import com.example.services.MediaService
import com.example.services.UpdateCheckResult
import com.example.services.UpdateService
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class MainUiState(
    val isSplashVisible: Boolean = true,
    val splashStatusText: String = "Initializing ZEUS...",
    val splashProgress: Float = 0.25f,
    val engineInitState: EngineInitState = EngineInitState.Initializing,
    val currentTab: MainTab = MainTab.DISCOVER,
    val selectedCategory: MediaCategory = MediaCategory.ALL,
    val searchQuery: String = "",
    val isAnalyzingUrl: Boolean = false,
    val isLoadingSheetMetadata: Boolean = false,
    val isRefreshingSheetFormats: Boolean = false,
    val catalogItems: List<MediaItem> = emptyList(),
    val visibleItems: List<MediaItem> = emptyList(),
    val bookmarkedIds: Set<String> = emptySet(),
    val samplePresets: List<SamplePreset> = emptyList(),
    val selectedMediaForSheet: MediaItem? = null,
    val downloadQueue: List<DownloadTask> = emptyList(),
    val completedFiles: List<DownloadTask> = emptyList(),
    val myFilesFilter: MyFilesFilter = MyFilesFilter.ALL,
    val previewingFile: DownloadTask? = null,
    val clipboardDetectedUrl: String? = null,
    val toastMessage: String? = null,
    val extractionErrorMessage: String? = null,
    val emptySearchHint: String? = null,
    val isCheckingForUpdates: Boolean = false,
    val isUpdatingEngine: Boolean = false,
    val engineUpdateStatus: String? = null,
    val availableUpdate: AppReleaseInfo? = null,
    val showUpdateModal: Boolean = false,
    val showUpdateBanner: Boolean = false,
    val showSettingsDialog: Boolean = false,
    val lastUpdateStatus: String = "Checking..."
) {
    val activeQueueCount: Int
        get() = downloadQueue.count {
            it.status == DownloadStatus.DOWNLOADING ||
                it.status == DownloadStatus.PROCESSING ||
                it.status == DownloadStatus.QUEUED
        }

    val totalQueueBadgeCount: Int
        get() = downloadQueue.size
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val mediaService = MediaService()
    private val updateService = UpdateService()
    private val repository = DownloadRepository(application.applicationContext, mediaService)

    private val _uiState = MutableStateFlow(
        MainUiState(samplePresets = mediaService.samplePresets)
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private var toastDismissJob: Job? = null
    private var analyzeJob: Job? = null
    private var sheetExtractJob: Job? = null
    private var lastHandledClipboardUrl: String? = null
    private var pendingSharedUrl: String? = null

    init {
        observeEngineState()
        observeRepositoryFlows()
        observeServiceToasts()
        runStartupSequence()
    }

    private fun observeEngineState() {
        viewModelScope.launch {
            ZeusApplication.engineInitState.collect { engineState ->
                _uiState.update { it.copy(engineInitState = engineState) }
            }
        }
    }

    private fun observeRepositoryFlows() {
        viewModelScope.launch {
            combine(
                repository.queueTasksFlow,
                DownloadForegroundService.liveProgressMap
            ) { persistedQueue, liveMap ->
                if (liveMap.isEmpty()) {
                    persistedQueue
                } else {
                    persistedQueue.map { task -> liveMap[task.id] ?: task }
                }
            }.collect { mergedQueue ->
                _uiState.update { it.copy(downloadQueue = mergedQueue) }
            }
        }
        viewModelScope.launch {
            repository.completedTasksFlow.collect { completed ->
                _uiState.update { it.copy(completedFiles = completed) }
            }
        }
        viewModelScope.launch {
            repository.bookmarkedIdsFlow.collect { bookmarks ->
                _uiState.update { state ->
                    state.copy(
                        bookmarkedIds = bookmarks,
                        visibleItems = filterCatalog(
                            catalog = state.catalogItems,
                            category = state.selectedCategory,
                            bookmarks = bookmarks,
                            query = state.searchQuery
                        )
                    )
                }
            }
        }
    }

    private fun observeServiceToasts() {
        viewModelScope.launch {
            DownloadForegroundService.toastEvents.collect { msg ->
                showToast(msg)
            }
        }
    }

    private fun runStartupSequence() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isSplashVisible = true,
                    splashStatusText = "Initializing Room & yt-dlp engine...",
                    splashProgress = 0.35f
                )
            }
            repository.initializeAndSyncMediaStore()
            ZeusApplication.ensureEnginesInitialized(getApplication())

            _uiState.update {
                it.copy(
                    splashStatusText = "Checking for updates...",
                    splashProgress = 0.72f,
                    isCheckingForUpdates = true
                )
            }
            val updateResult = updateService.checkForUpdates()

            _uiState.update {
                it.copy(
                    splashStatusText = "Loading media catalog...",
                    splashProgress = 1.0f
                )
            }
            val catalog = mediaService.fetchDiscoverFeed()
            delay(250L)

            _uiState.update { state ->
                val filtered = filterCatalog(
                    catalog = catalog,
                    category = state.selectedCategory,
                    bookmarks = state.bookmarkedIds,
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
                    isCheckingForUpdates = false,
                    availableUpdate = updateInfo,
                    showUpdateModal = showModal,
                    showUpdateBanner = showBanner,
                    lastUpdateStatus = statusNote
                )
            }

            pendingSharedUrl?.let { shared ->
                pendingSharedUrl = null
                submitSearchOrAnalyzeUrl(shared)
            }
        }
    }

    private data class UpdateResolution(
        val release: AppReleaseInfo?,
        val showModal: Boolean,
        val showBanner: Boolean,
        val status: String
    )

    fun handleIncomingSharedText(rawText: String?) {
        val extracted = MediaService.extractFirstUrl(rawText) ?: return
        lastHandledClipboardUrl = extracted
        _uiState.update { it.copy(clipboardDetectedUrl = null, currentTab = MainTab.DISCOVER) }
        if (_uiState.value.isSplashVisible) {
            pendingSharedUrl = extracted
        } else {
            submitSearchOrAnalyzeUrl(extracted)
        }
    }

    fun onClipboardTextObserved(rawClipboardText: String?) {
        val url = MediaService.extractFirstUrl(rawClipboardText) ?: return
        if (url == lastHandledClipboardUrl) return
        if (_uiState.value.searchQuery.trim() == url) return
        _uiState.update { it.copy(clipboardDetectedUrl = url) }
    }

    fun dismissClipboardBanner() {
        val current = _uiState.value.clipboardDetectedUrl
        if (current != null) {
            lastHandledClipboardUrl = current
        }
        _uiState.update { it.copy(clipboardDetectedUrl = null) }
    }

    fun extractClipboardUrl() {
        val target = _uiState.value.clipboardDetectedUrl ?: return
        lastHandledClipboardUrl = target
        _uiState.update { it.copy(clipboardDetectedUrl = null) }
        submitSearchOrAnalyzeUrl(target)
    }

    fun updateYtDlpEngine() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isUpdatingEngine = true,
                    engineUpdateStatus = "Checking yt-dlp stable release..."
                )
            }
            val result = mediaService.updateYtDlpEngine(getApplication())
            result.onSuccess { message ->
                _uiState.update {
                    it.copy(
                        isUpdatingEngine = false,
                        engineUpdateStatus = message
                    )
                }
                showToast(message)
            }.onFailure { err ->
                val friendly = MediaService.mapYoutubeDlError(err)
                _uiState.update {
                    it.copy(
                        isUpdatingEngine = false,
                        engineUpdateStatus = "Update failed: $friendly"
                    )
                }
                showToast("Engine update failed")
            }
        }
    }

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

    fun dismissExtractionError() {
        _uiState.update { it.copy(extractionErrorMessage = null) }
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
                emptySearchHint = null,
                extractionErrorMessage = null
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
                emptySearchHint = null,
                extractionErrorMessage = null
            )
        }
    }

    fun submitSearchOrAnalyzeUrl(inputOverride: String? = null) {
        val query = (inputOverride ?: _uiState.value.searchQuery).trim()
        if (query.isEmpty()) {
            showToast("Enter a keyword or paste a media link")
            return
        }

        val isDirectUrl = MediaService.isLikelyMediaUrl(query)
        analyzeJob?.cancel()
        sheetExtractJob?.cancel()
        analyzeJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    searchQuery = query,
                    isAnalyzingUrl = true,
                    isLoadingSheetMetadata = isDirectUrl,
                    selectedMediaForSheet = if (isDirectUrl) null else it.selectedMediaForSheet,
                    emptySearchHint = null,
                    extractionErrorMessage = null
                )
            }

            val result = mediaService.analyzeUrlOrQuery(
                context = getApplication(),
                rawInput = query,
                currentCatalog = _uiState.value.catalogItems
            )

            _uiState.update { state ->
                when {
                    result.isDirectUrlMatch && result.mediaItem != null -> {
                        state.copy(
                            isAnalyzingUrl = false,
                            isLoadingSheetMetadata = false,
                            isRefreshingSheetFormats = false,
                            selectedMediaForSheet = result.mediaItem,
                            extractionErrorMessage = null
                        )
                    }
                    result.isDirectUrlMatch && result.errorMessage != null -> {
                        state.copy(
                            isAnalyzingUrl = false,
                            isLoadingSheetMetadata = false,
                            selectedMediaForSheet = null,
                            extractionErrorMessage = result.errorMessage
                        )
                    }
                    else -> {
                        state.copy(
                            isAnalyzingUrl = false,
                            isLoadingSheetMetadata = false,
                            visibleItems = result.filteredCatalog,
                            emptySearchHint = result.errorMessage
                        )
                    }
                }
            }
            if (result.isDirectUrlMatch && result.errorMessage != null) {
                showToast(result.errorMessage)
            } else if (!result.isDirectUrlMatch) {
                showToast("Paste a direct media URL or open the Browser tab")
            }
        }
    }

    fun onPresetClicked(preset: SamplePreset) {
        submitSearchOrAnalyzeUrl(preset.url)
    }

    fun openDownloadSheet(mediaItem: MediaItem) {
        sheetExtractJob?.cancel()
        val cached = MediaService.getCachedMediaInfo(mediaItem.sourceUrl)
        if (cached != null) {
            _uiState.update {
                it.copy(
                    selectedMediaForSheet = cached.copy(thumbnailResKey = mediaItem.thumbnailResKey),
                    isLoadingSheetMetadata = false,
                    isRefreshingSheetFormats = false,
                    extractionErrorMessage = null
                )
            }
            return
        }

        _uiState.update {
            it.copy(
                selectedMediaForSheet = mediaItem,
                isLoadingSheetMetadata = false,
                isRefreshingSheetFormats = true,
                extractionErrorMessage = null
            )
        }
        sheetExtractJob = viewModelScope.launch {
            val extracted = mediaService.extractMediaInfo(getApplication(), mediaItem.sourceUrl)
            extracted.onSuccess { liveItem ->
                _uiState.update { state ->
                    if (state.selectedMediaForSheet?.id == mediaItem.id) {
                        state.copy(
                            selectedMediaForSheet = liveItem.copy(thumbnailResKey = mediaItem.thumbnailResKey),
                            isRefreshingSheetFormats = false
                        )
                    } else {
                        state.copy(isRefreshingSheetFormats = false)
                    }
                }
            }.onFailure {
                _uiState.update { it.copy(isRefreshingSheetFormats = false) }
            }
        }
    }

    fun dismissDownloadSheet() {
        analyzeJob?.cancel()
        sheetExtractJob?.cancel()
        _uiState.update {
            it.copy(
                selectedMediaForSheet = null,
                isLoadingSheetMetadata = false,
                isRefreshingSheetFormats = false,
                isAnalyzingUrl = false
            )
        }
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
            ytdlpFormatSelector = format.ytdlpFormatSelector,
            isAudioExtraction = format.isAudioExtraction,
            audioBitrateKbps = format.audioBitrateKbps,
            totalBytes = format.estimatedSizeBytes,
            downloadedBytes = 0L,
            progressFloat = 0f,
            speedBytesPerSec = 0L,
            etaSeconds = -1L,
            statusText = "Starting background download...",
            status = DownloadStatus.QUEUED,
            createdAtMillis = now
        )

        _uiState.update { state ->
            state.copy(
                selectedMediaForSheet = null,
                isLoadingSheetMetadata = false,
                isRefreshingSheetFormats = false
            )
        }
        showToast("Downloading ${format.label} in background...")

        viewModelScope.launch {
            repository.upsertTask(task)
            DownloadForegroundService.startTask(getApplication(), task.id)
        }
    }

    fun pauseDownload(taskId: String) {
        if (DownloadForegroundService.isRunning) {
            DownloadForegroundService.pauseTask(getApplication(), taskId)
        } else {
            viewModelScope.launch {
                repository.getTaskById(taskId)?.let { task ->
                    repository.upsertTask(
                        task.copy(
                            status = DownloadStatus.PAUSED,
                            speedBytesPerSec = 0L,
                            statusText = "Paused"
                        )
                    )
                }
            }
        }
    }

    fun resumeDownload(taskId: String) {
        DownloadForegroundService.resumeTask(getApplication(), taskId)
    }

    fun retryDownload(taskId: String) {
        DownloadForegroundService.resumeTask(getApplication(), taskId)
        showToast("Retrying download...")
    }

    fun cancelDownload(taskId: String) {
        if (DownloadForegroundService.isRunning) {
            DownloadForegroundService.cancelTask(getApplication(), taskId)
        } else {
            viewModelScope.launch {
                repository.removeTask(taskId)
                showToast("Download canceled")
            }
        }
    }

    fun pauseAllDownloads() {
        DownloadForegroundService.pauseAll(getApplication())
    }

    fun resumeAllDownloads() {
        DownloadForegroundService.resumeAll(getApplication())
    }

    fun toggleBookmark(mediaId: String) {
        val currentBookmarks = _uiState.value.bookmarkedIds.toMutableSet()
        val added = if (currentBookmarks.contains(mediaId)) {
            currentBookmarks.remove(mediaId)
            false
        } else {
            currentBookmarks.add(mediaId)
            true
        }
        viewModelScope.launch {
            repository.saveBookmarks(currentBookmarks)
        }
        showToast(if (added) "Saved to Bookmarks" else "Removed from Bookmarks")
    }

    fun selectMyFilesFilter(filter: MyFilesFilter) {
        _uiState.update { it.copy(myFilesFilter = filter) }
    }

    fun rescanDownloadsStorage() {
        viewModelScope.launch {
            val foundCount = repository.syncDownloadsZeusFolder()
            showToast(
                if (foundCount > 0) {
                    "Indexed $foundCount new file(s) in Downloads/ZEUS"
                } else {
                    "Downloads/ZEUS is up to date"
                }
            )
        }
    }

    fun renameCompletedFile(task: DownloadTask, newTitle: String) {
        viewModelScope.launch {
            val result = repository.renameCompletedFile(task, newTitle)
            result.onSuccess { updated ->
                _uiState.update { state ->
                    state.copy(
                        previewingFile = if (state.previewingFile?.id == updated.id) updated else state.previewingFile
                    )
                }
                showToast("Renamed to ${updated.title}")
            }.onFailure { err ->
                showToast(err.localizedMessage ?: "Unable to rename file")
            }
        }
    }

    fun deleteCompletedFile(taskId: String) {
        val target = _uiState.value.completedFiles.firstOrNull { it.id == taskId } ?: return
        _uiState.update { state ->
            state.copy(
                previewingFile = if (state.previewingFile?.id == taskId) null else state.previewingFile
            )
        }
        viewModelScope.launch {
            repository.deleteCompletedFile(target)
        }
        showToast("Deleted from Downloads/ZEUS")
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
            delay(2600L)
            _uiState.update { state ->
                if (state.toastMessage == message) state.copy(toastMessage = null) else state
            }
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
