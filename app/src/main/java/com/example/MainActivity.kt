package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Folder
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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.model.MainTab
import com.example.model.MediaCategory
import com.example.ui.MainUiState
import com.example.ui.MainViewModel
import com.example.ui.components.MediaPreviewDialog
import com.example.ui.components.SnapTubeTopBar
import com.example.ui.components.SnaptubeDownloadSheet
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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SnapTubeTheme {
                SnapTubeApp()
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

private val snapTubeNavTabs = listOf(
    NavTabSpec(
        tab = MainTab.DISCOVER,
        label = "Discover",
        activeIcon = Icons.Rounded.Explore,
        inactiveIcon = Icons.Outlined.Explore,
        testTag = "nav_tab_discover"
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
fun SnapTubeApp(
    viewModel: MainViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // Back navigation support for modal sheet, preview player, and secondary tabs
    BackHandler(enabled = uiState.selectedMediaForSheet != null) {
        viewModel.dismissDownloadSheet()
    }
    BackHandler(enabled = uiState.previewingFile != null) {
        viewModel.closeFilePreview()
    }
    BackHandler(
        enabled = uiState.selectedMediaForSheet == null &&
            uiState.previewingFile == null &&
            uiState.currentTab != MainTab.DISCOVER
    ) {
        viewModel.selectTab(MainTab.DISCOVER)
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBackground)
    ) {
        val useNavigationRail = maxWidth >= 840.dp

        Scaffold(
            containerColor = ObsidianBackground,
            contentWindowInsets = WindowInsets.navigationBars,
            topBar = {
                SnapTubeTopBar(
                    searchQuery = uiState.searchQuery,
                    isAnalyzing = uiState.isAnalyzingUrl,
                    activeDownloadCount = uiState.activeQueueCount,
                    onQueryChange = viewModel::onSearchQueryChanged,
                    onSubmitQuery = { viewModel.submitSearchOrAnalyzeUrl() },
                    onClearQuery = viewModel::clearSearchQuery,
                    onPasteAndAnalyze = { pasted -> viewModel.submitSearchOrAnalyzeUrl(pasted) },
                    onEmptyClipboard = {
                        viewModel.showToast("Clipboard is empty — tap a Quick Link below")
                    },
                    onDownloadsClick = { viewModel.selectTab(MainTab.DOWNLOADS) }
                )
            },
            bottomBar = {
                if (!useNavigationRail) {
                    SnapTubeBottomBar(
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
                        SnapTubeNavRail(
                            currentTab = uiState.currentTab,
                            downloadsBadgeCount = uiState.totalQueueBadgeCount,
                            completedBadgeCount = uiState.completedFiles.size,
                            onSelectTab = viewModel::selectTab
                        )
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        MainTabContent(
                            uiState = uiState,
                            viewModel = viewModel,
                            onShareFile = { file ->
                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, file.title)
                                    putExtra(
                                        Intent.EXTRA_TEXT,
                                        "${file.title} (${file.formatLabel})\n${file.sourceUrl}"
                                    )
                                }
                                context.startActivity(
                                    Intent.createChooser(shareIntent, "Share media via")
                                )
                            }
                        )
                    }
                }

                // Floating Snaptube Toast Notification Banner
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
                                .testTag("snaptube_toast_banner")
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

    // Signature Snaptube Download Modal Bottom Sheet
    uiState.selectedMediaForSheet?.let { media ->
        SnaptubeDownloadSheet(
            mediaItem = media,
            onDismiss = viewModel::dismissDownloadSheet,
            onSelectFormat = { format ->
                viewModel.startDownload(media, format)
            }
        )
    }

    // In-App Media Preview Player Dialog
    uiState.previewingFile?.let { file ->
        MediaPreviewDialog(
            task = file,
            onDismiss = viewModel::closeFilePreview
        )
    }
}

@Composable
private fun MainTabContent(
    uiState: MainUiState,
    viewModel: MainViewModel,
    onShareFile: (com.example.model.DownloadTask) -> Unit
) {
    when (uiState.currentTab) {
        MainTab.DISCOVER -> {
            DiscoverScreen(
                items = uiState.visibleItems,
                selectedCategory = uiState.selectedCategory,
                bookmarkedIds = uiState.bookmarkedIds,
                samplePresets = uiState.samplePresets,
                emptyHint = uiState.emptySearchHint,
                onCategorySelected = viewModel::selectCategory,
                onPresetClicked = viewModel::onPresetClicked,
                onOpenDownloadSheet = viewModel::openDownloadSheet,
                onToggleBookmark = viewModel::toggleBookmark,
                onResetFilters = {
                    viewModel.clearSearchQuery()
                    viewModel.selectCategory(MediaCategory.ALL)
                }
            )
        }
        MainTab.MY_FILES -> {
            MyFilesScreen(
                completedFiles = uiState.completedFiles,
                selectedFilter = uiState.myFilesFilter,
                onSelectFilter = viewModel::selectMyFilesFilter,
                onPlayFile = viewModel::openFilePreview,
                onShareFile = onShareFile,
                onDeleteFile = viewModel::deleteCompletedFile,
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
private fun SnapTubeBottomBar(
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
            snapTubeNavTabs.forEach { spec ->
                val selected = currentTab == spec.tab
                val badgeCount = when (spec.tab) {
                    MainTab.DOWNLOADS -> downloadsBadgeCount
                    MainTab.MY_FILES -> completedBadgeCount
                    MainTab.DISCOVER -> 0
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
                                "${spec.label} ($completedBadgeCount)"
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
private fun SnapTubeNavRail(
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
        snapTubeNavTabs.forEach { spec ->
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
                            "${spec.label} ($completedBadgeCount)"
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
