package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.model.DownloadTask
import com.example.model.MainTab
import com.example.model.MediaFormatType
import com.example.services.DownloadForegroundService
import com.example.ui.MainUiState
import com.example.ui.MainViewModel
import com.example.ui.components.ClipboardDetectedBanner
import com.example.ui.components.MediaPreviewDialog
import com.example.ui.components.SnapTubeTopBar
import com.example.ui.components.SnaptubeDownloadSheet
import com.example.ui.components.UpdateAvailableBanner
import com.example.ui.components.UpdateAvailableDialog
import com.example.ui.components.ZeusSettingsDialog
import com.example.ui.components.ZeusSplashScreen
import com.example.ui.screens.BrowserScreen
import com.example.ui.screens.DiscoverScreen
import com.example.ui.screens.DownloadsQueueScreen
import com.example.ui.screens.MyFilesScreen
import com.example.ui.theme.CharcoalSurface
import com.example.ui.theme.ElectricRed
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.SnapTubeTheme
import com.example.ui.theme.SnapYellow
import com.example.ui.theme.SnapYellowMuted
import com.example.ui.theme.SubtleBorder
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.io.File

class MainActivity : ComponentActivity() {

    private val mainViewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        dispatchIncomingIntent(intent)
        setContent {
            SnapTubeTheme {
                ZeusApp(viewModel = mainViewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        dispatchIncomingIntent(intent)
    }

    private fun dispatchIncomingIntent(intent: Intent?) {
        if (intent == null) return
        when {
            intent.action == Intent.ACTION_SEND && intent.type == "text/plain" -> {
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                mainViewModel.handleIncomingSharedText(sharedText)
            }
            intent.getBooleanExtra(DownloadForegroundService.EXTRA_OPEN_DOWNLOADS_TAB, false) -> {
                mainViewModel.selectTab(MainTab.DOWNLOADS)
            }
            intent.getBooleanExtra(DownloadForegroundService.EXTRA_OPEN_MY_FILES_TAB, false) -> {
                mainViewModel.selectTab(MainTab.MY_FILES)
            }
        }
    }
}

private data class NavTabSpec(
    val tab: MainTab,
    val label: String,
    val activeIcon: ImageVector,
    val inactiveIcon: ImageVector,
    val testTag: String
)

private val zeusNavTabs = listOf(
    NavTabSpec(
        tab = MainTab.DISCOVER,
        label = "Discover",
        activeIcon = Icons.Rounded.Explore,
        inactiveIcon = Icons.Outlined.Explore,
        testTag = "nav_tab_discover"
    ),
    NavTabSpec(
        tab = MainTab.BROWSER,
        label = "Browser",
        activeIcon = Icons.Rounded.Language,
        inactiveIcon = Icons.Outlined.Language,
        testTag = "nav_tab_browser"
    ),
    NavTabSpec(
        tab = MainTab.MY_FILES,
        label = "My Files",
        activeIcon = Icons.Rounded.Folder,
        inactiveIcon = Icons.Outlined.Folder,
        testTag = "nav_tab_my_files"
    ),
    NavTabSpec(
        tab = MainTab.DOWNLOADS,
        label = "Downloads",
        activeIcon = Icons.Rounded.Download,
        inactiveIcon = Icons.Outlined.Download,
        testTag = "nav_tab_downloads"
    )
)

@Composable
fun ZeusApp(
    viewModel: MainViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val windowInfo = LocalWindowInfo.current

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { /* Service runs regardless; permission enables lock-screen/tray progress notification */ }

    LaunchedEffect(windowInfo.isWindowFocused, uiState.isSplashVisible) {
        if (windowInfo.isWindowFocused && !uiState.isSplashVisible) {
            val copiedText = runCatching { clipboardManager.getText()?.text }.getOrNull()
            viewModel.onClipboardTextObserved(copiedText)
        }
    }

    BackHandler(enabled = uiState.showUpdateModal) {
        viewModel.dismissUpdateModal()
    }
    BackHandler(enabled = uiState.showSettingsDialog) {
        viewModel.closeSettingsDialog()
    }
    BackHandler(enabled = uiState.selectedMediaForSheet != null || uiState.isLoadingSheetMetadata) {
        viewModel.dismissDownloadSheet()
    }
    BackHandler(enabled = uiState.previewingFile != null) {
        viewModel.closeFilePreview()
    }
    BackHandler(
        enabled = !uiState.showUpdateModal &&
            !uiState.showSettingsDialog &&
            uiState.selectedMediaForSheet == null &&
            !uiState.isLoadingSheetMetadata &&
            uiState.previewingFile == null &&
            uiState.currentTab != MainTab.DISCOVER
    ) {
        viewModel.selectTab(MainTab.DISCOVER)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBackground)
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useNavigationRail = maxWidth >= 840.dp

            Scaffold(
                containerColor = ObsidianBackground,
                contentWindowInsets = WindowInsets.navigationBars,
                topBar = {
                    if (uiState.currentTab != MainTab.BROWSER) {
                        SnapTubeTopBar(
                            searchQuery = uiState.searchQuery,
                            isAnalyzing = uiState.isAnalyzingUrl,
                            activeDownloadCount = uiState.activeQueueCount,
                            hasUpdateAvailable = uiState.availableUpdate != null,
                            onQueryChange = viewModel::onSearchQueryChanged,
                            onSubmitQuery = { viewModel.submitSearchOrAnalyzeUrl() },
                            onClearQuery = viewModel::clearSearchQuery,
                            onPasteAndAnalyze = { pasted -> viewModel.submitSearchOrAnalyzeUrl(pasted) },
                            onEmptyClipboard = {
                                viewModel.showToast("Clipboard is empty — paste or type any media link")
                            },
                            onDownloadsClick = { viewModel.selectTab(MainTab.DOWNLOADS) },
                            onSettingsClick = viewModel::openSettingsDialog
                        )
                    }
                },
                bottomBar = {
                    if (!useNavigationRail) {
                        ZeusBottomBar(
                            currentTab = uiState.currentTab,
                            downloadsBadgeCount = uiState.totalQueueBadgeCount,
                            completedBadgeCount = uiState.completedFiles.size,
                            onSelectTab = viewModel::selectTab
                        )
                    }
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        if (useNavigationRail) {
                            ZeusNavRail(
                                currentTab = uiState.currentTab,
                                downloadsBadgeCount = uiState.totalQueueBadgeCount,
                                completedBadgeCount = uiState.completedFiles.size,
                                onSelectTab = viewModel::selectTab
                            )
                        }

                        Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                            AnimatedVisibility(
                                visible = uiState.clipboardDetectedUrl != null && !uiState.isSplashVisible
                            ) {
                                uiState.clipboardDetectedUrl?.let { detectedUrl ->
                                    ClipboardDetectedBanner(
                                        detectedUrl = detectedUrl,
                                        onDownloadClick = viewModel::extractClipboardUrl,
                                        onDismiss = viewModel::dismissClipboardBanner,
                                        modifier = if (uiState.currentTab == MainTab.BROWSER) {
                                            Modifier.statusBarsPadding()
                                        } else {
                                            Modifier
                                        }
                                    )
                                }
                            }

                            AnimatedVisibility(
                                visible = uiState.clipboardDetectedUrl == null &&
                                    uiState.showUpdateBanner &&
                                    uiState.availableUpdate != null &&
                                    uiState.currentTab != MainTab.BROWSER
                            ) {
                                uiState.availableUpdate?.let { release ->
                                    UpdateAvailableBanner(
                                        release = release,
                                        onViewUpdate = viewModel::openUpdateModal,
                                        onDismiss = viewModel::dismissUpdateBanner
                                    )
                                }
                            }

                            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                MainTabContent(
                                    uiState = uiState,
                                    viewModel = viewModel,
                                    onShareFile = { file ->
                                        shareDownloadedFile(context, file)
                                    }
                                )
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = uiState.toastMessage != null,
                        enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                        exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 20.dp, vertical = 14.dp)
                    ) {
                        uiState.toastMessage?.let { msg ->
                            Surface(
                                color = CharcoalSurface,
                                shape = RoundedCornerShape(24.dp),
                                shadowElevation = 8.dp,
                                modifier = Modifier
                                    .border(1.dp, SnapYellow.copy(alpha = 0.65f), RoundedCornerShape(24.dp))
                                    .testTag("zeus_toast_banner")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = "Notification",
                                        tint = SnapYellow,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = msg,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = TextPrimary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = uiState.isSplashVisible,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            ZeusSplashScreen(
                statusText = uiState.splashStatusText,
                progress = uiState.splashProgress
            )
        }
    }

    if (uiState.isLoadingSheetMetadata || uiState.selectedMediaForSheet != null) {
        SnaptubeDownloadSheet(
            mediaItem = uiState.selectedMediaForSheet,
            isLoadingMetadata = uiState.isLoadingSheetMetadata,
            isRefreshingFormats = uiState.isRefreshingSheetFormats,
            onDismiss = viewModel::dismissDownloadSheet,
            onSelectFormat = { format ->
                val media = uiState.selectedMediaForSheet ?: return@SnaptubeDownloadSheet
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                viewModel.startDownload(media, format)
            }
        )
    }

    uiState.previewingFile?.let { file ->
        MediaPreviewDialog(
            task = file,
            onDismiss = viewModel::closeFilePreview
        )
    }

    if (uiState.showSettingsDialog) {
        ZeusSettingsDialog(
            isCheckingForUpdates = uiState.isCheckingForUpdates,
            isUpdatingEngine = uiState.isUpdatingEngine,
            lastUpdateStatus = uiState.lastUpdateStatus,
            engineUpdateStatus = uiState.engineUpdateStatus,
            onCheckUpdatesNow = viewModel::checkForUpdatesManually,
            onUpdateEngineNow = viewModel::updateYtDlpEngine,
            onPreviewUpdatePrompt = viewModel::previewUpdateAvailable,
            onDismiss = viewModel::closeSettingsDialog
        )
    }

    if (uiState.showUpdateModal) {
        uiState.availableUpdate?.let { release ->
            UpdateAvailableDialog(
                release = release,
                onUpdateNow = {
                    viewModel.dismissUpdateModal()
                    if (release.isSimulatedPreview) {
                        viewModel.showToast("Ready for release ${release.latestVersionTag}")
                    } else {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(release.downloadUrl))
                            )
                        }.onFailure {
                            viewModel.showToast("Could not open release page")
                        }
                    }
                },
                onLater = viewModel::dismissUpdateModal
            )
        }
    }
}

private fun shareDownloadedFile(context: android.content.Context, file: DownloadTask) {
    val shareUri: Uri? = when {
        !file.contentUri.isNullOrBlank() -> Uri.parse(file.contentUri)
        !file.localFilePath.isNullOrBlank() -> runCatching {
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                File(file.localFilePath)
            )
        }.getOrNull()
        else -> null
    }

    val intent = if (shareUri != null) {
        Intent(Intent.ACTION_SEND).apply {
            type = if (file.formatType == MediaFormatType.AUDIO) "audio/*" else "video/*"
            putExtra(Intent.EXTRA_STREAM, shareUri)
            putExtra(Intent.EXTRA_SUBJECT, file.title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    } else {
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, file.title)
            putExtra(Intent.EXTRA_TEXT, "${file.title} (${file.formatLabel})\n${file.sourceUrl}")
        }
    }
    context.startActivity(Intent.createChooser(intent, "Share ${file.title}"))
}

@Composable
private fun MainTabContent(
    uiState: MainUiState,
    viewModel: MainViewModel,
    onShareFile: (DownloadTask) -> Unit
) {
    when (uiState.currentTab) {
        MainTab.DISCOVER -> {
            DiscoverScreen(
                extractionErrorMessage = uiState.extractionErrorMessage,
                onDismissExtractionError = viewModel::dismissExtractionError
            )
        }
        MainTab.BROWSER -> {
            BrowserScreen(
                onExtractUrl = { url -> viewModel.submitSearchOrAnalyzeUrl(url) },
                modifier = Modifier.statusBarsPadding()
            )
        }
        MainTab.MY_FILES -> {
            MyFilesScreen(
                completedFiles = uiState.completedFiles,
                selectedFilter = uiState.myFilesFilter,
                onSelectFilter = viewModel::selectMyFilesFilter,
                onPlayFile = viewModel::openFilePreview,
                onRenameFile = viewModel::renameCompletedFile,
                onShareFile = onShareFile,
                onDeleteFile = viewModel::deleteCompletedFile,
                onRescanStorage = viewModel::rescanDownloadsStorage,
                onGoDiscover = { viewModel.selectTab(MainTab.DISCOVER) }
            )
        }
        MainTab.DOWNLOADS -> {
            DownloadsQueueScreen(
                queueTasks = uiState.downloadQueue,
                onPauseTask = viewModel::pauseDownload,
                onResumeTask = viewModel::resumeDownload,
                onRetryTask = viewModel::retryDownload,
                onCancelTask = viewModel::cancelDownload,
                onPauseAll = viewModel::pauseAllDownloads,
                onResumeAll = viewModel::resumeAllDownloads,
                onGoDiscover = { viewModel.selectTab(MainTab.DISCOVER) }
            )
        }
    }
}

@Composable
private fun ZeusBottomBar(
    currentTab: MainTab,
    downloadsBadgeCount: Int,
    completedBadgeCount: Int,
    onSelectTab: (MainTab) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(SubtleBorder)
                .padding(top = 1.dp)
        )
        NavigationBar(
            containerColor = CharcoalSurface,
            contentColor = TextPrimary,
            windowInsets = WindowInsets.navigationBars,
            tonalElevation = 0.dp
        ) {
            zeusNavTabs.forEach { spec ->
                val selected = currentTab == spec.tab
                val badgeCount = when (spec.tab) {
                    MainTab.DOWNLOADS -> downloadsBadgeCount
                    MainTab.MY_FILES -> completedBadgeCount
                    else -> 0
                }
                NavigationBarItem(
                    selected = selected,
                    onClick = { onSelectTab(spec.tab) },
                    modifier = Modifier.testTag(spec.testTag),
                    icon = {
                        BadgedBox(
                            badge = {
                                if (badgeCount > 0 && spec.tab == MainTab.DOWNLOADS) {
                                    Badge(
                                        containerColor = ElectricRed,
                                        contentColor = TextPrimary
                                    ) {
                                        Text(
                                            text = badgeCount.toString(),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        ) {
                            Icon(
                                imageVector = if (selected) spec.activeIcon else spec.inactiveIcon,
                                contentDescription = spec.label
                            )
                        }
                    },
                    label = {
                        Text(
                            text = if (spec.tab == MainTab.MY_FILES && completedBadgeCount > 0) {
                                "Files ($completedBadgeCount)"
                            } else {
                                spec.label
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                        )
                    },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = SnapYellow,
                        selectedTextColor = SnapYellow,
                        indicatorColor = SnapYellowMuted,
                        unselectedIconColor = TextSecondary,
                        unselectedTextColor = TextSecondary
                    )
                )
            }
        }
    }
}

@Composable
private fun ZeusNavRail(
    currentTab: MainTab,
    downloadsBadgeCount: Int,
    completedBadgeCount: Int,
    onSelectTab: (MainTab) -> Unit
) {
    NavigationRail(
        containerColor = CharcoalSurface,
        contentColor = TextPrimary,
        modifier = Modifier.border(1.dp, SubtleBorder)
    ) {
        zeusNavTabs.forEach { spec ->
            val selected = currentTab == spec.tab
            NavigationRailItem(
                selected = selected,
                onClick = { onSelectTab(spec.tab) },
                modifier = Modifier
                    .padding(vertical = 6.dp)
                    .testTag("${spec.testTag}_rail"),
                icon = {
                    BadgedBox(
                        badge = {
                            if (spec.tab == MainTab.DOWNLOADS && downloadsBadgeCount > 0) {
                                Badge(
                                    containerColor = ElectricRed,
                                    contentColor = TextPrimary
                                ) {
                                    Text(
                                        text = downloadsBadgeCount.toString(),
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                        }
                    ) {
                        Icon(
                            imageVector = if (selected) spec.activeIcon else spec.inactiveIcon,
                            contentDescription = spec.label
                        )
                    }
                },
                label = {
                    Text(
                        text = if (spec.tab == MainTab.MY_FILES && completedBadgeCount > 0) {
                            "Files ($completedBadgeCount)"
                        } else {
                            spec.label
                        },
                        style = MaterialTheme.typography.labelSmall
                    )
                },
                colors = NavigationRailItemDefaults.colors(
                    selectedIconColor = SnapYellow,
                    selectedTextColor = SnapYellow,
                    indicatorColor = SnapYellowMuted,
                    unselectedIconColor = TextSecondary,
                    unselectedTextColor = TextSecondary
                )
            )
        }
    }
}
