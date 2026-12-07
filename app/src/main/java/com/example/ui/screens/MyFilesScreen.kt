package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.DownloadTask
import com.example.model.MediaFormatType
import com.example.services.MediaService
import com.example.ui.theme.CharcoalSurface
import com.example.ui.theme.DarkInk
import com.example.ui.theme.ElectricRed
import com.example.ui.theme.ElectricRedMuted
import com.example.ui.theme.ElevatedSurface
import com.example.ui.theme.MusicBlue
import com.example.ui.theme.MusicBlueMuted
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.SnapYellow
import com.example.ui.theme.SubtleBorder
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MyFilesScreen(
    completedFiles: List<DownloadTask>,
    selectedFilter: MediaFormatType,
    onSelectFilter: (MediaFormatType) -> Unit,
    onPlayFile: (DownloadTask) -> Unit,
    onShareFile: (DownloadTask) -> Unit,
    onDeleteFile: (String) -> Unit,
    onGoDiscover: () -> Unit,
    modifier: Modifier = Modifier
) {
    val videoFiles = completedFiles.filter { it.formatType == MediaFormatType.VIDEO }
    val audioFiles = completedFiles.filter { it.formatType == MediaFormatType.AUDIO }
    val visibleFiles = if (selectedFilter == MediaFormatType.VIDEO) videoFiles else audioFiles
    val totalStorageBytes = completedFiles.sumOf { it.totalBytes }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBackground),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(modifier = Modifier.height(8.dp))

            // Storage Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = "My Files",
                        style = MaterialTheme.typography.headlineMedium,
                        color = TextPrimary
                    )
                    Text(
                        text = "${completedFiles.size} offline files · ${MediaService.formatBytes(totalStorageBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Segmented Video & Audio Tabs
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(CharcoalSurface)
                    .border(1.dp, SubtleBorder, RoundedCornerShape(14.dp))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                MyFilesSegmentTab(
                    label = "Video (${videoFiles.size})",
                    icon = Icons.Rounded.Videocam,
                    selected = selectedFilter == MediaFormatType.VIDEO,
                    onClick = { onSelectFilter(MediaFormatType.VIDEO) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("my_files_video_tab")
                )
                MyFilesSegmentTab(
                    label = "Audio (${audioFiles.size})",
                    icon = Icons.Rounded.MusicNote,
                    selected = selectedFilter == MediaFormatType.AUDIO,
                    onClick = { onSelectFilter(MediaFormatType.AUDIO) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("my_files_audio_tab")
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            if (visibleFiles.isEmpty()) {
                MyFilesEmptyState(
                    filterType = selectedFilter,
                    onGoDiscover = onGoDiscover
                )
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("my_files_list")
                ) {
                    items(visibleFiles, key = { it.id }) { file ->
                        CompletedFileCard(
                            file = file,
                            onPlay = { onPlayFile(file) },
                            onShare = { onShareFile(file) },
                            onDelete = { onDeleteFile(file.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MyFilesSegmentTab(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .height(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) SnapYellow else Color.Transparent)
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (selected) DarkInk else TextSecondary,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            color = if (selected) DarkInk else TextSecondary,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
        )
    }
}

@Composable
private fun CompletedFileCard(
    file: DownloadTask,
    onPlay: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    val isAudio = file.formatType == MediaFormatType.AUDIO
    val dateLabel = SimpleDateFormat("MMM d, HH:mm", Locale.US)
        .format(Date(file.completedAtMillis ?: file.createdAtMillis))

    Surface(
        color = CharcoalSurface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, SubtleBorder, RoundedCornerShape(16.dp))
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onPlay)
            .testTag("completed_file_${file.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(102.dp)
                    .height(68.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(ElevatedSurface),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(id = file.resolvedDrawable()),
                    contentDescription = file.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize()
                )
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(Color.Black.copy(alpha = 0.35f))
                )
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(SnapYellow),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isAudio) Icons.Rounded.MusicNote else Icons.Rounded.PlayArrow,
                        contentDescription = "Play ${file.title}",
                        tint = DarkInk,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.Black.copy(alpha = 0.78f))
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = file.durationText,
                        style = MaterialTheme.typography.labelSmall,
                        color = TextPrimary
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = file.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(5.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(if (isAudio) MusicBlueMuted else ElectricRedMuted)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = file.formatLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isAudio) MusicBlue else ElectricRed,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = MediaService.formatBytes(file.totalBytes),
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                }
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = "${file.channelName} · $dateLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                IconButton(
                    onClick = onShare,
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("share_file_${file.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Share,
                        contentDescription = "Share ${file.title}",
                        tint = TextPrimary,
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("delete_file_${file.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Delete ${file.title}",
                        tint = ElectricRed,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun MyFilesEmptyState(
    filterType: MediaFormatType,
    onGoDiscover: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 54.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(68.dp)
                .clip(CircleShape)
                .background(CharcoalSurface),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.FolderOpen,
                contentDescription = "Empty files",
                tint = SnapYellow,
                modifier = Modifier.size(34.dp)
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = if (filterType == MediaFormatType.VIDEO) {
                "No downloaded videos yet"
            } else {
                "No downloaded audio tracks yet"
            },
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Pick any track or video from Discover or paste a link to save it offline.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(18.dp))
        Button(
            onClick = onGoDiscover,
            colors = ButtonDefaults.buttonColors(
                containerColor = SnapYellow,
                contentColor = DarkInk
            ),
            modifier = Modifier.testTag("my_files_go_discover_button")
        ) {
            Text(text = "Explore Discover", fontWeight = FontWeight.Bold)
        }
    }
}
